package com.openminis.app.provider

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test

class PrivateTranslationRequestTest {
    /** Never executed; no mock server or real network is needed. */
    private class FakeCall : Call {
        var cancellations = 0
        override fun request(): Request = Request.Builder().url("https://example.invalid").build()
        override fun execute(): Response = error("Must never execute")
        override fun enqueue(responseCallback: Callback): Unit = error("Must never enqueue")
        override fun cancel() { cancellations++ }
        override fun isExecuted(): Boolean = false
        override fun isCanceled(): Boolean = cancellations > 0
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = FakeCall()
    }

    @Test fun closeCancelsOwnedCallsOnlyAndIsIdempotent() {
        val request = PrivateTranslationRequest()
        val owned = FakeCall()
        val sibling = FakeCall()
        request.track(owned)
        request.close()
        request.close()
        assertEquals(1, owned.cancellations)
        assertEquals(0, sibling.cancellations)
    }

    @Test fun cancellationBeforeRegistrationCancelsLateCall() {
        val request = PrivateTranslationRequest()
        request.close()
        val late = FakeCall()
        request.track(late)
        assertTrue(late.isCanceled())
    }

    @Test fun multipleOwnedCallsAreCancelledWithoutGlobalDispatcherAccess() {
        val request = PrivateTranslationRequest()
        val calls = List(3) { FakeCall() }
        calls.forEach(request::track)
        request.close()
        assertTrue(calls.all { it.isCanceled() })
    }

    @Test fun privateLazyDiagnosticsNeverEvaluatePayload() {
        val log = PrivateProviderLog { true }
        log.debug("test") { error("Source must not be evaluated") }
        log.trace("test") { error("Response must not be evaluated") }
        assertFalse(log.traceEnabled)
    }
}
