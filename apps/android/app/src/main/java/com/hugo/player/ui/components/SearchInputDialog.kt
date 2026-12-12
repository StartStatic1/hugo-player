package com.hugo.player.ui.components

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Busca do CELULAR em popup (Filmes/Séries/Canais).
 *
 * O campo nativo embutido direto na tela pesada (grade de capas / prévia de
 * vídeo) congelava o app ao tocar: o teclado nem subia e o Android fechava
 * (ANR). No popup leve — mesmo caminho do adicionar playlist, que funciona —
 * digita dentro do campo com o teclado embaixo, sem tela-cheia e sem brigar
 * com o foco/redimensionamento da tela de trás.
 */
@Composable
fun SearchInputDialog(
    title: String,
    hint: String,
    text: String,
    onChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    HugoCompactDialog(onDismissRequest = onDismiss, maxWidth = 460.dp) {
        HugoDialogTitle(title)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, HugoColors.Pink, RoundedCornerShape(50))
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, null, tint = HugoColors.TextMuted)
            NoExtractEditText(
                value = text, onChange = onChange,
                hint = hint, hintColor = HugoColors.TextDim,
                imeAction = EditorInfo.IME_ACTION_SEARCH,
                onImeAction = onSearch,
                startPaddingDp = 10, endPaddingDp = 4,
                autoFocus = true,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HugoPillButton(
                label = "Limpar", onClick = onClear,
                modifier = Modifier.weight(1f), minHeight = 44.dp, fontSize = 14.sp,
            )
            HugoPillButton(
                label = "Buscar", icon = Icons.Default.Search, primary = true, onClick = onSearch,
                modifier = Modifier.weight(1f), minHeight = 44.dp, fontSize = 14.sp,
            )
        }
    }
}
