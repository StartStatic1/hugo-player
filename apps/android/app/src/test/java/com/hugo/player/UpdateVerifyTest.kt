package com.hugo.player

import com.hugo.player.data.UpdateVerify
import com.hugo.player.data.UpdateVerify.Expected
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateVerifyTest {
    private val me = "com.hugo.player"
    private val sha = "ab".repeat(32)

    @Test fun tudoConfere() = assertNull(UpdateVerify.check(Expected(sha.uppercase(), me, 78), sha, me, 78L, me))
    @Test fun releaseAntigaSemCampos_soConfereOPacote() = assertNull(UpdateVerify.check(Expected(null, null, null), "ff", me, 99L, me))
    @Test fun hashDiferente_recusa() = assertNotNull(UpdateVerify.check(Expected(sha, me, 78), "cd".repeat(32), me, 78L, me))
    @Test fun outroPacote_recusa() = assertNotNull(UpdateVerify.check(Expected(null, null, null), "ff", "com.evil.app", 78L, me))
    @Test fun apkInvalido_recusa() = assertNotNull(UpdateVerify.check(Expected(null, null, null), "ff", null, null, me))
    @Test fun pacotePublicadoDiferente_recusa() = assertNotNull(UpdateVerify.check(Expected(null, "com.hugoplayer.app", null), "ff", me, 78L, me))
    @Test fun versionCodeDiferente_recusa() = assertNotNull(UpdateVerify.check(Expected(sha, me, 78), sha, me, 77L, me))
}
