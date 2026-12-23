package com.openminis.app.i18n

import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderInstance

/** Pure policy shared by the chooser and the last-moment runner validation. */
object TranslationPolicy {
    const val MAX_SOURCE_CHARS = 20_000
    const val MAX_TARGET_CHARS = 80

    fun usableEntries(entries: List<ModelEntry>, instances: List<ProviderInstance>): List<ModelEntry> =
        entries.filter { entry ->
            !entry.isHidden && !entry.isUnavailableFromProvider && entry.model.isTextOutput &&
                instances.any { it.id == entry.providerInstanceId && it.isEnabled }
        }

    fun validInput(source: String, target: String): Boolean =
        source.isNotBlank() && source.length <= MAX_SOURCE_CHARS &&
            target.isNotBlank() && target.length <= MAX_TARGET_CHARS &&
            target.none { it.isISOControl() }
}
