package com.openminis.app.tools

import com.openminis.app.accessibility.ScreenPrivacy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UiScreenPrivacyTest {
    @Test fun recognizesPasswordFlagsAndObviousFieldNames() {
        assertTrue(ScreenPrivacy.isSensitive(true, "ordinary"))
        listOf("password", "login_pwd", "OTP", "verification_code", "验证码", "输入密码", "动态码").forEach {
            assertTrue(it, ScreenPrivacy.isSensitive(false, it))
        }
        assertFalse(ScreenPrivacy.isSensitive(false, "Search", "com.example:id/search"))
        assertEquals(ScreenPrivacy.REDACTED, ScreenPrivacy.redact("synthetic-secret", true))
        assertEquals("Search", ScreenPrivacy.redact("Search", false))
    }

    @Test fun compactAndFullDumpRedactTextAndDescription() {
        for (compact in listOf(true, false)) {
            val node = JSONObject().put("text", "synthetic-secret").put("contentDesc", "synthetic-desc")
            if (compact) node.put("sensitive", true)
            else node.put("isPassword", true).put("resourceId", "password_synthetic-secret")
            val raw = JSONObject().put("ok", true).put("data", JSONObject().put("nodes", org.json.JSONArray().put(node)))
            val safe = UiScreenOutput.sanitize(raw.toString())!!
            assertFalse(safe.contains("synthetic-secret"))
            assertFalse(safe.contains("synthetic-desc"))
            assertTrue(safe.contains(ScreenPrivacy.REDACTED))
        }
    }

    @Test fun otpResourceOrDescriptionRedactsWholeField() {
        for (labelKey in listOf("resourceId", "contentDesc", "description", "hint", "label")) {
            val raw = JSONObject().put("ok", true).put("data", JSONObject()
                .put(labelKey, "OTP").put("text", "synthetic-code").put("value", "synthetic-value"))
            val safe = UiScreenOutput.sanitize(raw.toString())!!
            assertFalse(safe.contains("synthetic-code"))
            assertFalse(safe.contains("synthetic-value"))
        }
    }

    @Test fun malformedAndFailedDumpNeverFallsBackToRawText() {
        assertNull(UiScreenOutput.sanitize("raw synthetic-secret"))
        assertNull(UiScreenOutput.sanitize("{\"ok\":false,\"error\":\"synthetic-secret\"}"))
        assertNull(UiScreenOutput.sanitize("{\"data\":{}}"))
    }

    @Test fun ordinaryLabelsAndCoordinatesArePreserved() {
        val safe = UiScreenOutput.sanitize("{\"ok\":true,\"data\":{\"text\":\"Search\",\"center\":{\"x\":20,\"y\":30}}}")!!
        val data = JSONObject(safe).getJSONObject("data")
        assertEquals("Search", data.getString("text"))
        assertEquals(20, data.getJSONObject("center").getInt("x"))
    }
}
