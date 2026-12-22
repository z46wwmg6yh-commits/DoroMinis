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
import kotlinx.coroutines.withContext

sealed class TranslationOutcome {
    data class Text(val value: String) : TranslationOutcome()
    data class Failed(val message: String) : TranslationOutcome()
}

/** [Ultra fusion] One translation path for the optional translate_text tool. */
object TranslationRunner {
    fun resolveEntry(entries: List<ModelEntry>, instances: List<ProviderInstance>, savedId: String?): ModelEntry? {
        fun usable(id: String): ModelEntry? {
            val entry = entries.find { it.id == id && !it.isHidden } ?: return null
            val inst = instances.find { it.id == entry.providerInstanceId } ?: return null
            return entry.takeIf { inst.isEnabled }
        }
        val saved = savedId?.takeIf { it.isNotBlank() }
        if (saved != null) return usable(saved)
        return entries.firstNotNullOfOrNull { if (it.isHidden) null else usable(it.id) }
    }

    fun resolveEntry(context: Context): ModelEntry? {
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return null
        val config = repo.config.value
        return resolveEntry(config.modelEntries, config.instances, TranslationPrefs.entryId(context))
    }

    suspend fun translate(context: Context, text: String, lang: String): TranslationOutcome {
        val app = context.applicationContext as? MinisApp
            ?: return TranslationOutcome.Failed("No model available")
        val repo = app.providerRepositoryOrNull ?: return TranslationOutcome.Failed("No model available")
        val entry = withContext(Dispatchers.IO) { resolveEntry(context) }
            ?: return TranslationOutcome.Failed("Select an enabled translation model")
        val instance = repo.instance(entry.providerInstanceId)
            ?: return TranslationOutcome.Failed("No model available")
        val key = runCatching { repo.requestCredential(instance) }.getOrNull()
            ?: return TranslationOutcome.Failed("No credential available")
        val target = lang.trim().ifBlank { TranslationPrefs.lang(context) }
        val source = text.trim()
        if (source.isEmpty()) return TranslationOutcome.Failed("Text is required")
        return try {
            val provider = ProviderFactory.create(
                instance, key, entry.model, context,
                ProviderFactory.oneOffSessionId(), entry.overrides,
            )
            val response = provider.sendMessage(
                messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = source)),
                systemPrompt = "You are a translator. Return only the translation into $target. No preface.",
                maxTokens = 4096,
                temperature = entry.overrides.temperature,
                thinkingLevel = ThinkingLevel.OFF,
            )
            val body = response.text.trim()
            if (body.isBlank()) TranslationOutcome.Failed("Empty translation")
            else TranslationOutcome.Text(body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TranslationOutcome.Failed(e.message ?: "Translation failed")
        }
    }
}
