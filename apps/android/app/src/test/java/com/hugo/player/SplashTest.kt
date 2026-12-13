package com.hugo.player

import com.hugo.player.ui.SPLASH_DURATION_MS
import com.hugo.player.ui.splashEaseOutBack
import com.hugo.player.ui.splashEaseOutBounce
import com.hugo.player.ui.splashEaseOutCubic
import com.hugo.player.ui.splashPhase
import com.hugo.player.ui.splashSkipKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashTest {
    @Test
    fun aberturaCurtaSemTravar() {
        // ~2-3s: nem piscada, nem espera longa
        assertTrue(SPLASH_DURATION_MS in 2000..3000)
    }

    @Test
    fun teclasQuePulamAbertura() {
        // OK/Voltar pula; setas nao (sao consumidas sem mover o foco da tela de baixo)
        assertTrue(splashSkipKey(android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(splashSkipKey(android.view.KeyEvent.KEYCODE_BACK))
        assertTrue(!splashSkipKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        assertTrue(!splashSkipKey(android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
    }

    @Test
    fun fasesLimitadas() {
        assertEquals(0f, splashPhase(0f, 0.85f, 1.50f), 0.001f) // coroa ainda nao desceu
        assertEquals(1f, splashPhase(2.55f, 0.85f, 1.50f), 0.001f) // coroa pousada
        assertEquals(0.5f, splashPhase(1.0f, 0.5f, 1.5f), 0.001f)
        assertEquals(1f, splashPhase(99f, 0f, 1f), 0.001f)
    }

    @Test
    fun easingsNosExtremos() {
        assertEquals(0f, splashEaseOutCubic(0f), 0.001f)
        assertEquals(1f, splashEaseOutCubic(1f), 0.001f)
        assertEquals(0f, splashEaseOutBack(0f), 0.001f)
        assertEquals(1f, splashEaseOutBack(1f), 0.001f)
        assertTrue(splashEaseOutBack(0.8f) > 1f) // H passa um pouquinho e assenta
        assertEquals(0f, splashEaseOutBounce(0f), 0.001f)
        assertEquals(1f, splashEaseOutBounce(1f), 0.001f)
        // quique: depois de pousar a coroa sobe um tiquinho e volta
        assertTrue(splashEaseOutBounce(0.55f) < 1f)
        assertTrue((0..100).all { splashEaseOutBounce(it / 100f) in 0f..1.001f })
    }
}
