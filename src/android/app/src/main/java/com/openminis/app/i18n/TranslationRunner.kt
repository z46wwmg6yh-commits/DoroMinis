package com.openminis.app.i18n

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class TranslationOutcome {
    data class Text(val value: String) : TranslationOutcome()
    data class Failed(val message: String) : TranslationOutcome()
}

/** [Ultra fusion] One translation path for the optional translate_text tool. */
object TranslationRunner {
    fun resolveEntry(entries: List<ModelEntry>, instances: List<ProviderInstance>, savedId: String?): ModelEntry? {
        val usable = TranslationPolicy.usableEntries(entries, instances)
        val saved = savedId?.takeIf { it.isNotBlank() }
        // A stale explicit choice must never silently route text to another provider.
        return if (saved != null) usable.find { it.id == saved } else usable.firstOrNull()
    }

    fun resolveEntry(context: Context): ModelEntry? {
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return null
        val config = repo.config.value
        return resolveEntry(config.modelEntries, config.instances, TranslationPrefs.entryId(context))
    }

    /** The three-argument tool API remains compatible; the page pins an explicit entry id. */
    suspend fun translate(
        context: Context, text: String, lang: String, requestedEntryId: String? = null,
        expectedEntry: ModelEntry? = null, expectedInstance: ProviderInstance? = null,
    ): TranslationOutcome = withContext(Dispatchers.IO) {
        val target = lang.trim().ifBlank { TranslationPrefs.lang(context) }
        if (!TranslationPolicy.validInput(text, target)) {
            return@withContext TranslationOutcome.Failed("Invalid translation input")
        }
        val app = context.applicationContext as? MinisApp
            ?: return@withContext TranslationOutcome.Failed("No model available")
        val repo = app.providerRepositoryOrNull
            ?: return@withContext TranslationOutcome.Failed("No model available")
        val config = repo.config.value
        val entry = resolveEntry(config.modelEntries, config.instances,
            requestedEntryId ?: TranslationPrefs.entryId(context))
            ?: return@withContext TranslationOutcome.Failed("Select an enabled translation model")
        val instance = config.instances.find { it.id == entry.providerInstanceId }?.copy()
            ?: return@withContext TranslationOutcome.Failed("No model available")
        if ((expectedEntry != null && expectedEntry != entry) ||
            (expectedInstance != null && expectedInstance != instance)) {
            return@withContext TranslationOutcome.Failed("Translation model changed; select again")
        }
        val request = com.openminis.app.provider.PrivateTranslationRequest()
        try {
            val key = repo.requestCredential(instance)
                ?: return@withContext TranslationOutcome.Failed("No credential available")
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            // Credential refresh can suspend. Revalidate metadata before constructing any request.
            val current = repo.config.value
            if (resolveEntry(current.modelEntries, current.instances, entry.id) != entry ||
                current.instances.find { it.id == instance.id } != instance) {
                return@withContext TranslationOutcome.Failed("Translation model changed; select again")
            }
            val provider = ProviderFactory.create(
                instance, key, entry.model, context,
                ProviderFactory.oneOffSessionId(), entry.overrides,
            )
            when (provider) {
                is com.openminis.app.provider.openai.OpenAIProvider -> provider.privateTranslationRequest = request
                is com.openminis.app.provider.anthropic.AnthropicProvider -> provider.privateTranslationRequest = request
                is com.openminis.app.provider.gemini.GeminiProvider -> provider.privateTranslationRequest = request
                else -> return@withContext TranslationOutcome.Failed("Unsupported translation provider")
            }
            kotlinx.coroutines.coroutineScope {
                // A sibling runs cancellation cleanup even when a provider blocks in Call.execute/read.
                val cancellation = launch(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    try { kotlinx.coroutines.awaitCancellation() } finally { request.close() }
                }
                try {
                    val response = provider.sendMessage(
                        messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = text.trim())),
                        systemPrompt = "You are a translator. Return only the translation into $target. No preface.",
                        maxTokens = 4096,
                        temperature = entry.overrides.temperature,
                        thinkingLevel = ThinkingLevel.OFF,
                    )
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val body = response.text.trim()
                    if (body.isBlank()) TranslationOutcome.Failed("Empty translation")
                    else TranslationOutcome.Text(body)
                } finally {
                    request.close()
                    cancellation.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            // Never expose exception messages, provider response bodies, source text or credentials.
            TranslationOutcome.Failed("Translation failed; check model and network settings")
        } finally {
            request.close()
        }
    }
}
