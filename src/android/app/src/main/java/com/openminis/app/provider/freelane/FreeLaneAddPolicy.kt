package com.openminis.app.provider.freelane

/**
 * [DoroMinis free-lane add-provider] Pure decisions for turning a directory
 * entry into a REAL provider instance through the existing
 * `ProviderRepository.addInstance` / `addEntry` / `addGroup` path.
 *
 * Deliberately free of Android/Compose/Room imports so the rules stay unit
 * testable. Nothing here creates, edits or deletes anything: the importer
 * asks these questions and then calls the repository mutators as-is.
 *
 * Two hard rules encoded here:
 *  - naming carries an unmistakable marker ("FreeLane - ") so a created
 *    instance/group can never be confused with a provider the user added by
 *    hand, and repeat clicks find the one we made instead of stacking more;
 *  - the Zen key is the directory's published public placeholder, and Kilo has
 *    NO key at all (the existing empty-key OpenAI-compat path), never a
 *    made-up value.
 */
object FreeLaneAddPolicy {
    /** Marker prefix for every instance/group this feature creates. */
    const val LABEL_PREFIX: String = "FreeLane - "

    private const val MAX_ID_LENGTH = 256

    /** Provider instance label for [lane] — always prefixed, always stable. */
    fun instanceLabel(lane: FreeLaneDirectory.Lane): String = LABEL_PREFIX + lane.label

    /** Model group name for [lane]; distinct from the instance label on purpose. */
    fun groupName(lane: FreeLaneDirectory.Lane): String = LABEL_PREFIX + lane.label + " (models)"

    /**
     * True only for an instance this feature created: our reserved label
     * prefix AND the lane's exact base URL. A provider the user added manually
     * against the same host but with their own label is NOT ours, so its
     * models/credentials are never touched.
     */
    fun isOwnInstance(label: String?, customBaseURL: String?, lane: FreeLaneDirectory.Lane): Boolean {
        val l = label?.trim().orEmpty()
        val base = customBaseURL?.trim()?.trimEnd('/').orEmpty()
        return l.startsWith(LABEL_PREFIX) && l == instanceLabel(lane) && base == lane.base.trimEnd('/')
    }

    /**
     * Mirrors how [FreeLaneDirectory.Lane] builds its own `/models` URL: the
     * base either already ends with `/v1` (Zen) or is used verbatim (Kilo).
     * Appending another `/v1` to Kilo would point the chat path at a URL the
     * directory itself never uses.
     */
    fun appendV1Suffix(lane: FreeLaneDirectory.Lane): Boolean = !lane.base.endsWith("/v1")

    /**
     * The API key to store for a NEWLY created instance, or null to store
     * nothing. Zen: the directory's own public placeholder ("public", sent as
     * `Authorization: Bearer public`) — a public literal, not a user secret.
     * Kilo: null — its gateway takes no Authorization header, which the
     * existing provider path already supports for a custom-base OpenAI-compat
     * instance with no stored key (`ProviderInstance.allowsEmptyAPIKey` ->
     * `ProviderFactory` -> `OpenAIProvider.applyKeyAuth` sends no header).
     */
    fun seedApiKey(lane: FreeLaneDirectory.Lane): String? = when (lane) {
        FreeLaneDirectory.Lane.ZEN -> "public"
        FreeLaneDirectory.Lane.KILO -> null
    }

    /**
     * Whether a lane can be added through the existing api-key provider
     * architecture at all. Both lanes can: Zen has a public placeholder key,
     * Kilo is a keyless custom-base OpenAI-compat endpoint, an explicitly
     * supported configuration on this build. Kept as a predicate so a future
     * lane that is neither can be disabled with an explanation instead of
     * getting an invented key.
     */
    fun laneSupported(lane: FreeLaneDirectory.Lane): Boolean =
        seedApiKey(lane) != null || lane.fixedAuth == null

    /**
     * Trim, drop blanks, drop over-long ids and de-duplicate while preserving
     * the caller's order. Ids are model ids from this directory (never free
     * text), but they still end up in persisted config, so the bound applies.
     */
    fun sanitizeModelIds(raw: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (id in raw) {
            val trimmed = id.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_ID_LENGTH) continue
            if (trimmed.any { it.isWhitespace() || it.isISOControl() }) continue
            out.add(trimmed)
        }
        return out.toList()
    }

    /**
     * A group is only extended when EVERY existing member already belongs to
     * [instanceId] (entry ids are the composite "<instanceId>/<modelId>" after
     * a save round-trip). A group of that name holding anything else is left
     * exactly as the user left it.
     */
    fun groupEditableBy(memberEntryIds: List<String>, instanceId: String): Boolean {
        if (instanceId.isBlank()) return false
        val prefix = "$instanceId/"
        return memberEntryIds.all { it.startsWith(prefix) }
    }
}
