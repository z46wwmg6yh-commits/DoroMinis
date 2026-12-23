package com.openminis.app.i18n

import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelOverrides
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import org.junit.Assert.*
import org.junit.Test

/** No Context, repository loading, credentials, sockets or user model data. */
class TranslationPolicyTest {
    private val provider = ProviderInstance("p", "Example", ProviderType.openai, ProviderCredential.apiKey)
    private val entry = ModelEntry("p", LLMModel("text", "Text", "OpenAI"), uuid = "entry")

    @Test fun explicitSelectionWinsOverOrder() {
        val other = entry.copy(uuid = "other")
        assertEquals(other, TranslationRunner.resolveEntry(listOf(entry, other), listOf(provider), "other"))
    }

    @Test fun invalidSavedChoiceNeverFallsBack() {
        assertNull(TranslationRunner.resolveEntry(listOf(entry), listOf(provider), "deleted"))
    }

    @Test fun noSavedChoiceOffersFirstUsableTextEntry() {
        assertEquals(entry, TranslationRunner.resolveEntry(listOf(entry), listOf(provider), null))
    }

    @Test fun disabledOrMissingProviderFailsClosed() {
        assertTrue(TranslationPolicy.usableEntries(listOf(entry), emptyList()).isEmpty())
        assertTrue(TranslationPolicy.usableEntries(listOf(entry), listOf(provider.copy(isEnabled = false))).isEmpty())
    }

    @Test fun hiddenAndUnavailableEntriesAreExcluded() {
        assertTrue(TranslationPolicy.usableEntries(
            listOf(entry.copy(isHidden = true), entry.copy(absentSince = 1L)), listOf(provider),
        ).isEmpty())
    }

    @Test fun explicitNonTextOutputIsExcludedIncludingOverrides() {
        val image = entry.copy(baseModel = entry.baseModel.copy(outputModalities = listOf("image")))
        val override = entry.copy(overrides = ModelOverrides(outputModalities = listOf("audio")))
        assertTrue(TranslationPolicy.usableEntries(listOf(image, override), listOf(provider)).isEmpty())
    }

    @Test fun unknownLegacyTextCapabilityRemainsCompatible() {
        assertEquals(listOf(entry), TranslationPolicy.usableEntries(listOf(entry), listOf(provider)))
    }

    @Test fun sourceAndTargetAreBoundedAndNonblank() {
        assertTrue(TranslationPolicy.validInput("Example", "中文"))
        assertFalse(TranslationPolicy.validInput(" ", "中文"))
        assertFalse(TranslationPolicy.validInput("Example", " "))
        assertFalse(TranslationPolicy.validInput("x".repeat(20_001), "中文"))
        assertFalse(TranslationPolicy.validInput("Example", "x".repeat(81)))
        assertFalse(TranslationPolicy.validInput("Example", "en\nother"))
    }
}
