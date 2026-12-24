package com.openminis.app.provider.freelane

import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelGroup
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.repository.ProviderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * [DoroMinis free-lane add-provider] The ONLY place in this feature that
 * writes provider config, and it writes exclusively through the existing
 * [ProviderRepository] mutators (`addInstance`, `saveApiKey`, `addEntry`,
 * `addGroup`, `updateGroup`) — the same calls `AddProviderScreen` /
 * `AddCustomModelScreen` already make. No new DB table, no new provider type,
 * no new request path, no network call.
 *
 * Guarantees:
 *  - nothing happens unless the caller passes the ids the user explicitly
 *    ticked (the screen only calls this after the consent checkbox is on);
 *  - repeat calls re-use the instance this feature created and skip models it
 *    already has, so double-tap never stacks duplicates;
 *  - no default group / default primary / agent-loop pin is written — the
 *    created group is an ordinary, unselected group;
 *  - a failure part-way is reported, NOT rolled back: nothing the user already
 *    had is deleted or reset, and anything already created stays created.
 */
object FreeLaneProviderImport {

    data class Outcome(
        val lane: FreeLaneDirectory.Lane,
        val instanceLabel: String,
        val createdInstance: Boolean,
        val credentialStored: Boolean,
        val createdModels: Int,
        val skippedModels: Int,
        val failedModels: Int,
        val groupName: String?,
        val groupCreated: Boolean,
        val groupUpdated: Boolean,
        val groupKept: Boolean = false,
        val error: String?,
    ) {
        val ok: Boolean get() = error == null
    }

    private fun outcome(
        lane: FreeLaneDirectory.Lane,
        error: String? = null,
        createdInstance: Boolean = false,
        credentialStored: Boolean = false,
        createdModels: Int = 0,
        skippedModels: Int = 0,
        failedModels: Int = 0,
        groupName: String? = null,
        groupCreated: Boolean = false,
        groupUpdated: Boolean = false,
        groupKept: Boolean = false,
    ) = Outcome(
        lane = lane,
        instanceLabel = FreeLaneAddPolicy.instanceLabel(lane),
        createdInstance = createdInstance,
        credentialStored = credentialStored,
        createdModels = createdModels,
        skippedModels = skippedModels,
        failedModels = failedModels,
        groupName = groupName,
        groupCreated = groupCreated,
        groupUpdated = groupUpdated,
        groupKept = groupKept,
        error = error,
    )

    private fun safeKind(t: Throwable): String =
        (t::class.simpleName ?: "error").take(48)

    /**
     * Create (or complete) the free-lane provider instance for [lane] and
     * import [requestedModelIds]. Runs on [Dispatchers.IO] because the
     * repository mutators persist synchronously.
     */
    suspend fun addToProviders(
        repo: ProviderRepository,
        lane: FreeLaneDirectory.Lane,
        requestedModelIds: List<String>,
    ): Outcome = withContext(Dispatchers.IO) {
        val wanted = FreeLaneAddPolicy.sanitizeModelIds(requestedModelIds)
        if (wanted.isEmpty()) return@withContext outcome(lane, error = "empty_selection")
        if (!FreeLaneAddPolicy.laneSupported(lane)) return@withContext outcome(lane, error = "lane_unsupported")

        // ── 1. Instance ──────────────────────────────────────────────────
        var createdInstance = false
        var credentialStored = false
        var groupKept = false
        val instance: ProviderInstance = try {
            val existing = repo.instances.firstOrNull {
                FreeLaneAddPolicy.isOwnInstance(it.label, it.customBaseURL, lane)
            }
            if (existing != null) {
                existing
            } else {
                val fresh = ProviderInstance(
                    id = UUID.randomUUID().toString(),
                    label = FreeLaneAddPolicy.instanceLabel(lane),
                    providerType = ProviderType.openAI,
                    credentialType = ProviderCredential.apiKey,
                    customBaseURL = lane.base,
                    appendV1Suffix = FreeLaneAddPolicy.appendV1Suffix(lane),
                )
                repo.addInstance(fresh)
                createdInstance = true
                // Zen: the directory's public placeholder key. Kilo: nothing
                // stored (keyless custom-base OpenAI-compat instance).
                // Deliberately only on CREATE: an existing instance keeps
                // whatever credential state the user left it in.
                val seed = FreeLaneAddPolicy.seedApiKey(lane)
                if (seed != null) {
                    credentialStored = runCatching { repo.saveApiKey(fresh.id, seed) }.isSuccess
                }
                repo.instance(fresh.id) ?: fresh
            }
        } catch (t: Throwable) {
            return@withContext outcome(lane, error = safeKind(t))
        }

        // ── 2. Model entries (user-selected ids only) ────────────────────
        var createdModels = 0
        var skippedModels = 0
        var failedModels = 0
        try {
            val existingIds = repo.entriesFor(instance.id).map { it.baseModel.id }.toSet()
            for (id in wanted) {
                if (id in existingIds) {
                    skippedModels++
                    continue
                }
                val entry = ModelEntry(
                    providerInstanceId = instance.id,
                    baseModel = LLMModel(
                        id = id,
                        displayName = id,
                        provider = lane.label,
                    ),
                    isCustom = true,
                )
                if (runCatching { repo.addEntry(entry) }.isSuccess) createdModels++ else failedModels++
            }
        } catch (t: Throwable) {
            return@withContext outcome(
                lane,
                error = safeKind(t),
                createdInstance = createdInstance,
                credentialStored = credentialStored,
                createdModels = createdModels,
                skippedModels = skippedModels,
                failedModels = failedModels,
            )
        }

        // ── 3. Ordinary (non-default) model group ────────────────────────
        var groupName: String? = null
        var groupCreated = false
        var groupUpdated = false
        try {
            val members = repo.entriesFor(instance.id)
                .filter { it.baseModel.id in wanted }
                .map { it.id }
            val name = FreeLaneAddPolicy.groupName(lane)
            val existingGroup = repo.config.value.modelGroups.firstOrNull { it.name == name }
            if (members.isNotEmpty()) {
                if (existingGroup == null) {
                    val group = ModelGroup(
                        name = name,
                        memberEntryIds = members.toMutableList(),
                    )
                    if (runCatching { repo.addGroup(group) }.isSuccess) {
                        groupCreated = true
                        groupName = name
                    }
                } else if (FreeLaneAddPolicy.groupEditableBy(existingGroup.memberEntryIds, instance.id)) {
                    val missing = members.filter { it !in existingGroup.memberEntryIds }
                    if (missing.isNotEmpty()) {
                        val updated = existingGroup.copy(
                            memberEntryIds = (existingGroup.memberEntryIds + missing).toMutableList(),
                        )
                        if (runCatching { repo.updateGroup(updated) }.isSuccess) groupUpdated = true
                    }
                    groupName = name
                } else {
                    // Group of that name holds entries this feature did not
                    // create: leave it exactly as the user left it.
                    groupKept = true
                    groupName = name
                }
            }
        } catch (t: Throwable) {
            return@withContext outcome(
                lane,
                error = safeKind(t),
                createdInstance = createdInstance,
                credentialStored = credentialStored,
                createdModels = createdModels,
                skippedModels = skippedModels,
                failedModels = failedModels,
            )
        }

        outcome(
            lane = lane,
            createdInstance = createdInstance,
            credentialStored = credentialStored,
            createdModels = createdModels,
            skippedModels = skippedModels,
            failedModels = failedModels,
            groupName = groupName,
            groupCreated = groupCreated,
            groupUpdated = groupUpdated,
            groupKept = groupKept,
        )
    }

    /** Result of undoing "Add as provider" for one lane. */
    data class RemoveOutcome(
        val lane: FreeLaneDirectory.Lane,
        val removed: Boolean,
        val removedModels: Int,
        val error: String?,
    ) {
        val ok: Boolean get() = error == null
    }

    /**
     * Remove the provider instance(s) this feature created for [lane]: only
     * instances matching [FreeLaneAddPolicy.isOwnInstance] (our exact label
     * AND the lane's own base URL) are touched — a provider the user added by
     * hand is never removed. Goes through the existing
     * [ProviderRepository.removeInstance], which already deletes the
     * instance's model entries and stored key, drops them from every model
     * group, and removes groups that became empty; a shared group that still
     * holds other entries keeps those entries untouched.
     */
    suspend fun removeFromProviders(
        repo: ProviderRepository,
        lane: FreeLaneDirectory.Lane,
    ): RemoveOutcome = withContext(Dispatchers.IO) {
        try {
            val own = repo.instances.filter {
                FreeLaneAddPolicy.isOwnInstance(it.label, it.customBaseURL, lane)
            }
            if (own.isEmpty()) return@withContext RemoveOutcome(lane, false, 0, null)
            var models = 0
            for (inst in own) {
                models += runCatching { repo.entriesFor(inst.id).size }.getOrDefault(0)
                repo.removeInstance(inst.id)
            }
            RemoveOutcome(lane, true, models, null)
        } catch (t: Throwable) {
            RemoveOutcome(lane, false, 0, safeKind(t))
        }
    }
}
