package com.hugo.player.ui.components

import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Campo de texto do CELULAR sem o modo tela-cheia do teclado.
 *
 * Em paisagem, o Gboard (e outros teclados) abre a edição "extract": o campo
 * some para uma faixa no topo e o teclado toma a tela — o popup por trás
 * desaparece e parece outro app. O Compose não expõe a flag que desliga isso
 * (IME_FLAG_NO_EXTRACT_UI só existe no EditorInfo de um EditText nativo),
 * então no celular o campo é um EditText com essa flag: digita dentro do
 * próprio popup, igual aos outros leitores. Na TV nada muda — quem chama
 * continua usando o OutlinedTextField com o fluxo de controle remoto.
 */
@Composable
fun NoExtractEditText(
    value: String,
    onChange: (String) -> Unit,
    hint: String?,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    textSizeSp: Float = 14f,
    textColor: Color = Color.White,
    hintColor: Color = Color(0xFF7C869E),
    imeAction: Int = EditorInfo.IME_ACTION_DONE,
    onImeAction: (() -> Unit)? = null,
    startPaddingDp: Int = 14,
    endPaddingDp: Int = 14,
    topPaddingDp: Int = 0,
    bottomPaddingDp: Int = 0,
    autoFocus: Boolean = false,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    val currentOnImeAction by rememberUpdatedState(onImeAction)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            EditText(ctx).apply {
                background = null
                setSingleLine(true)
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                textSize = textSizeSp
                setTextColor(textColor.toArgb())
                setHintTextColor(hintColor.toArgb())
                highlightColor = AndroidColor.argb(90, 236, 72, 153)
                val density = resources.displayMetrics.density
                setPadding(
                    (startPaddingDp * density).toInt(), (topPaddingDp * density).toInt(),
                    (endPaddingDp * density).toInt(), (bottomPaddingDp * density).toInt(),
                )
                inputType = when {
                    isPassword && keyboardType == KeyboardType.NumberPassword ->
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    isPassword ->
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    keyboardType == KeyboardType.Uri ->
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or
                            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    keyboardType == KeyboardType.Number || keyboardType == KeyboardType.NumberPassword ->
                        InputType.TYPE_CLASS_NUMBER
                    keyboardType == KeyboardType.Email ->
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    else ->
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                }
                // o coração da correção: sem extract, sem fullscreen — o teclado
                // abre embaixo e o campo continua dentro do popup/tela
                imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                    EditorInfo.IME_FLAG_NO_FULLSCREEN or imeAction
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == imeAction || actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_NEXT
                    ) {
                        currentOnImeAction?.invoke()
                        currentOnImeAction != null
                    } else false
                }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val text = s?.toString().orEmpty()
                        if (text != tag) {
                            tag = text
                            currentOnChange(text)
                        }
                    }
                })
                tag = value
                setText(value)
                setSelection(value.length)
                if (autoFocus) {
                    // popup de busca: já abre com o teclado embaixo, sem 2º toque
                    post {
                        requestFocus()
                        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                            as? android.view.inputmethod.InputMethodManager
                        imm?.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        },
        update = { edit ->
            if (edit.hint?.toString() != hint) edit.hint = hint
            val current = edit.text?.toString().orEmpty()
            if (current != value) {
                // valor mudou por fora (limpar busca, trim): sincroniza sem
                // disparar o watcher de volta e sem jogar o cursor pro início
                edit.tag = value
                val sel = edit.selectionStart.coerceIn(0, value.length)
                edit.setText(value)
                runCatching { edit.setSelection(sel) }
            }
        },
    )
}
