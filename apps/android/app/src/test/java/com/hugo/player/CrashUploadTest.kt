package com.hugo.player

import com.hugo.player.data.CrashLog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashUploadTest {
    @Test fun sanitizeForUploadStripsUrlsAndCredentials() {
        val raw = "Falha em http://user:pass@iptv.provedor.net:8080/get.php?username=maria&password=segredo token=abc123 fim"
        val clean = CrashLog.sanitizeForUpload(raw, 400)
        assertFalse(clean.contains("iptv.provedor.net"))
        assertFalse(clean.contains("maria"))
        assertFalse(clean.contains("segredo"))
        assertFalse(clean.contains("abc123"))
        assertTrue(clean.contains("[url-removida]"))
        assertTrue(clean.contains("token=[removido]"))
    }

    @Test fun buildReportJsonIncludesStructuredFieldsWithoutSensitiveData() {
        val json = CrashLog.buildReportJson(
            appVersion = "0.5.83",
            versionCode = 88,
            androidVersion = "14",
            deviceManufacturer = "Changhong",
            deviceModel = "AI PONT BR",
            lastStep = "Player ao vivo: canal 5",
            reason = "O Android fechou o app por falta de memória.",
            exitDetail = "exitReason=3 status=9 rss=310MB pss=180MB",
            summary = "stack https://lista.secreta.com/live/u/p/5.ts",
            occurredAtMs = 1_766_260_800_000L,
            thread = "-",
        )
        val o = JSONObject(json)
        assertEquals("0.5.83", o.getString("appVersion"))
        assertEquals(88, o.getInt("versionCode"))
        assertEquals("14", o.getString("androidVersion"))
        assertEquals("Changhong", o.getString("deviceManufacturer"))
        assertEquals("AI PONT BR", o.getString("deviceModel"))
        assertEquals("Player ao vivo: canal 5", o.getString("lastStep"))
        assertTrue(o.getString("exitDetail").contains("exitReason=3"))
        assertFalse(o.getString("summary").contains("lista.secreta.com"))
    }
}
