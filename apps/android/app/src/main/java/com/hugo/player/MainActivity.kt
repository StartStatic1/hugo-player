package com.hugo.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import com.hugo.player.data.AppSettings
import com.hugo.player.data.CrashLog
import com.hugo.player.ui.AppNavigation
import com.hugo.player.ui.CrashNotice
import com.hugo.player.ui.HugoSplash
import com.hugo.player.ui.LiveTvCache
import com.hugo.player.vpn.VpnManager
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** diálogo do sistema "Permitir conexão VPN" (uma vez só; depois o Android lembra) */
    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        VpnManager.onConsentResult(it.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VpnManager.init(this)
        // pré-baixa em segundo plano a config da VPN automática: já fica salva antes de abrir canal bloqueado
        if (VpnManager.isEnabled && VpnManager.autoEnabled) lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { VpnManager.prepareConfig(VpnManager.DEFAULT_COUNTRY) }
        }
        if (VpnManager.isEnabled) lifecycleScope.launch {
            VpnManager.consentRequest.collect { intent ->
                if (intent != null) runCatching { vpnConsent.launch(intent) }
                    .onFailure { VpnManager.onConsentResult(false) }
            }
        }
        CrashLog.install(this, BuildConfig.VERSION_NAME)
        CrashLog.uploadPendingAsync(this)
        AppSettings.init(this)
        com.hugo.player.ui.I18n.init()
        com.hugo.player.net.SecureDns.mode = AppSettings.secureDns
        com.hugo.player.net.SecureDns.preferIpv4 = AppSettings.preferIpv4
        LiveTvCache.load(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF07080F))) {
                Surface(Modifier.fillMaxSize()) {
                    // Abertura animada por cima enquanto o app carrega por baixo.
                    // A abertura NÃO toma o foco nem tranca o app: quem recebe o
                    // foco inicial é a tela de baixo (home/playlists); as teclas
                    // durante a abertura são consumidas aqui (OK/Voltar pula).
                    // Antes: canFocus=false + foco na abertura = ao sair dela o
                    // D-pad ficava sem pouso (home não descia pro Continuar).
                    var showSplash by remember { mutableStateOf(true) }
                    Box(
                        Modifier.fillMaxSize().onPreviewKeyEvent { ev ->
                            if (!showSplash) return@onPreviewKeyEvent false
                            if (ev.type == KeyEventType.KeyDown) {
                                if (com.hugo.player.ui.splashSkipKey(ev.key.nativeKeyCode)) showSplash = false
                            }
                            true
                        }
                    ) {
                        AppNavigation()
                        AnimatedVisibility(
                            visible = showSplash,
                            exit = fadeOut(androidx.compose.animation.core.tween(280)),
                        ) {
                            HugoSplash { showSplash = false }
                        }
                        CrashNotice()
                    }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); CrashLog.setForeground(true) }
    override fun onPause() { CrashLog.setForeground(false); super.onPause() }
}