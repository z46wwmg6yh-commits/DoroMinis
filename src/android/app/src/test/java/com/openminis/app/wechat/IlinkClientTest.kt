package com.openminis.app.wechat

import io.github.nanomuse.wechat.IlinkClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [WeChat/iLink] Wire-level checks for the ClawBot HTTP client: endpoint paths,
 * required headers, response parsing and the 4000-char text split. Runs against
 * MockWebServer — no WeChat account or network involved.
 */
class IlinkClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun base(): String = server.url("/").toString().trimEnd('/')

    @Test
    fun requestQrCode_parsesAndSendsPublicHeaders() {
        server.enqueue(
            MockResponse().setBody(
                """{"qrcode":"QR_VALUE","qrcode_img_content":"https://ilinkai.weixin.qq.com/ilink/q/abc"}""",
            ),
        )
        val qr = IlinkClient(base()).requestQrCode(listOf("old-token"))
        assertEquals("QR_VALUE", qr.qrcode)
        assertEquals("https://ilinkai.weixin.qq.com/ilink/q/abc", qr.content)

        val req = server.takeRequest()
        assertEquals("/ilink/bot/get_bot_qrcode?bot_type=3", req.path)
        assertEquals("bot", req.getHeader("iLink-App-Id"))
        assertEquals("196608", req.getHeader("iLink-App-ClientVersion"))
        assertNotNull(req.getHeader("X-WECHAT-UIN"))
        assertEquals(null, req.getHeader("Authorization"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("old-token", body.getJSONArray("local_token_list").getString(0))
    }

    @Test
    fun getUpdates_parsesMessageAndCursor() {
        server.enqueue(
            MockResponse().setBody(
                """
                {"ret":0,"errcode":0,"errmsg":"","get_updates_buf":"CUR2","longpolling_timeout_ms":35000,
                 "msgs":[{"message_id":"1234567890123456789","from_user_id":"wxid_a@im.wechat","to_user_id":"bot@im.bot",
                   "message_type":1,"message_state":2,"context_token":"CT1","create_time_ms":1700000000000,
                   "item_list":[{"type":1,"text_item":{"text":"在吗"}}]}]}
                """.trimIndent(),
            ),
        )
        val r = IlinkClient(base(), "bot-token").getUpdates("CUR1")
        assertTrue(r.ok)
        assertEquals("CUR2", r.cursor)
        assertEquals(1, r.msgs.size)
        val m = r.msgs[0]
        assertEquals("wxid_a@im.wechat", m.fromUserId)
        assertEquals("CT1", m.contextToken)
        assertEquals("在吗", m.text)
        assertEquals(1, m.messageType)
        assertEquals(2, m.messageState)

        val req = server.takeRequest()
        assertEquals("/ilink/bot/getupdates", req.path)
        assertEquals("ilink_bot_token", req.getHeader("AuthorizationType"))
        assertEquals("Bearer bot-token", req.getHeader("Authorization"))
        assertEquals("CUR1", JSONObject(req.body.readUtf8()).getString("get_updates_buf"))
    }

    @Test
    fun getUpdates_retMinus14_isFailure() {
        server.enqueue(MockResponse().setBody("""{"ret":-14,"errmsg":"session expired"}"""))
        val r = IlinkClient(base(), "bot-token").getUpdates("")
        assertFalse(r.ok)
        assertEquals(-14, r.ret)
    }

    @Test
    fun sendText_carriesContextTokenAndMessageShape() {
        server.enqueue(MockResponse().setBody("""{"ret":0,"message_id":"m1"}"""))
        val res = IlinkClient(base(), "bot-token").sendText("wxid_a@im.wechat", "CT1", "你好呀")
        assertTrue(res.ok)

        val req = server.takeRequest()
        assertEquals("/ilink/bot/sendmessage", req.path)
        val msg = JSONObject(req.body.readUtf8()).getJSONObject("msg")
        assertEquals("", msg.getString("from_user_id"))
        assertEquals("wxid_a@im.wechat", msg.getString("to_user_id"))
        assertEquals("CT1", msg.getString("context_token"))
        assertEquals(2, msg.getInt("message_type"))
        assertEquals(2, msg.getInt("message_state"))
        assertTrue(msg.getString("client_id").startsWith("doro-android:"))
        val item = msg.getJSONArray("item_list").getJSONObject(0)
        assertEquals(1, item.getInt("type"))
        assertEquals("你好呀", item.getJSONObject("text_item").getString("text"))
    }

    @Test
    fun sendText_emptyBody_isFailure() {
        server.enqueue(MockResponse().setBody(""))
        val res = IlinkClient(base(), "bot-token").sendText("u", "ct", "hi")
        assertFalse(res.ok)
    }

    @Test
    fun chunkText_splitsUnderLimitWithoutBreakingSurrogates() {
        val emoji = "🍊"
        val text = emoji.repeat(5)
        val parts = IlinkClient.chunkText(text, limit = 4)
        assertEquals(3, parts.size) // 2+2+1 emoji: 🍊 is 2 UTF-16 units, never split
        assertEquals(text, parts.joinToString(""))
        assertEquals(emptyList<String>(), IlinkClient.chunkText("   "))
    }

    @Test
    fun wechatUin_isBase64OfDecimalUint32() {
        val v = IlinkClient.wechatUin()
        val decoded = String(java.util.Base64.getDecoder().decode(v), Charsets.UTF_8)
        assertTrue(decoded.all { it.isDigit() })
        assertTrue(decoded.toLong() in 0..0xFFFFFFFFL)
    }
}
