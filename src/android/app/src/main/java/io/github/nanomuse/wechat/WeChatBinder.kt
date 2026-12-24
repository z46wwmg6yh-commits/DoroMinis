package io.github.nanomuse.wechat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.openminis.app.logging.AppLogger

/**
 * [WeChat/iLink] Drives the scan-bind flow: fetch a QR code, long-poll its
 * status (PIN challenge, redirect, expiry refresh ×3) and persist the four
 * credentials on `confirmed`. UI only renders [state] and feeds the PIN back.
 */
class WeChatBinder(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val pinFlow = MutableStateFlow<String?>(null)

    data class UiState(
        val active: Boolean = false,
        val qrContent: String = "",
        val qrRound: Int = 0,
        val status: String = "idle", // idle|wait|scaned|need_pin|pin_wrong|expired|confirmed|already_bound|failed
        val message: String = "",
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { runBind() }
    }

    fun cancel() {
        job?.cancel()
        job = null
        pinFlow.value = null
        _state.value = UiState()
    }

    fun submitPin(pin: String) {
        val clean = pin.filter { it.isDigit() }.take(8)
        if (clean.isNotEmpty()) pinFlow.value = clean
    }

    fun release() {
        cancel()
        scope.cancel()
    }

    private suspend fun runBind() {
        var refresh = 0
        var host: String? = null
        try {
            while (scope.isActive && refresh <= MAX_REFRESH) {
                _state.value = UiState(active = true, status = "wait", message = "")
                val qr = try {
                    IlinkClient().requestQrCode(WeChatBot.recentTokens(app))
                } catch (e: Exception) {
                    _state.value = UiState(active = true, status = "failed", message = e.message ?: "网络错误")
                    return
                }
                _state.value = UiState(active = true, qrContent = qr.content, qrRound = refresh, status = "wait")
                val poll = IlinkClient()
                var verify: String? = null
                var askedPinFor: String? = null
                while (scope.isActive) {
                    val st = try {
                        poll.pollQrStatus(qr.qrcode, verify, host)
                    } catch (e: Exception) {
                        null
                    }
                    if (st == null) {
                        delay(1_000)
                        continue
                    }
                    val s = st.status
                    when {
                        s == "confirmed" -> {
                            WeChatBot.saveBinding(app, st.botToken, st.baseUrl, st.botId, st.userId)
                            WeChatBot.setPausedUntil(app, 0L)
                            _state.value = _state.value.copy(status = "confirmed", active = false, qrContent = "")
                            pinFlow.value = null
                            return
                        }
                        s == "binded_redirect" -> {
                            _state.value = _state.value.copy(status = "already_bound", active = false, qrContent = "")
                            pinFlow.value = null
                            return
                        }
                        s == "scaned_but_redirect" -> {
                            if (st.redirectHost.isNotBlank()) host = st.redirectHost
                            _state.value = _state.value.copy(status = "scaned")
                        }
                        s == "expired" -> {
                            refresh += 1
                            _state.value = _state.value.copy(status = "expired", message = "")
                            break
                        }
                        s == "verify_code_blocked" -> {
                            verify = null
                            pinFlow.value = null
                            refresh += 1
                            _state.value = _state.value.copy(status = "expired", message = "")
                            break
                        }
                        s.contains("need_verifycode") -> {
                            if (verify != null) {
                                // the PIN we sent was rejected → ask again
                                verify = null
                                pinFlow.value = null
                                _state.value = _state.value.copy(status = "pin_wrong")
                            } else if (askedPinFor != s) {
                                askedPinFor = s
                                pinFlow.value = null
                                _state.value = _state.value.copy(status = "need_pin")
                            }
                            val pin = pinFlow.filterNotNull().first()
                            verify = pin
                            _state.value = _state.value.copy(status = "scaned", message = "")
                        }
                        s == "scaned" || s == "scanned" -> {
                            // once accepted, stop resending the verify code
                            if (verify != null) verify = null
                            _state.value = _state.value.copy(status = "scaned")
                        }
                        else -> { /* wait */ }
                    }
                    delay(500)
                }
            }
            _state.value = UiState(active = false, status = "failed", message = "二维码过期次数过多，请重新开始")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.warning(TAG, "bind failed: ${e.javaClass.simpleName}: ${e.message}")
            _state.value = UiState(active = false, status = "failed", message = e.message ?: "绑定失败")
        }
    }

    companion object {
        private const val TAG = "WeChatBinder"
        private const val MAX_REFRESH = 3
    }
}
