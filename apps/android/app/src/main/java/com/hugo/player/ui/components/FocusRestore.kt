package com.hugo.player.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties

/**
 * Substitui Modifier.focusRestorer() em listas Lazy (bug do Compose 1.7 no D-pad:
 * "Release should only be called once" em LazyLayoutPinnableItem ao sair e voltar para a lista).
 * Ao entrar na lista, vai para o item [index] (que deve ter [requester]) se ele estiver na tela;
 * senão deixa o Compose escolher (Default). Nunca devolve um requester sem item ligado.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.lazyFocusRestore(state: LazyListState, requester: FocusRequester, index: () -> Int): Modifier =
    focusProperties {
        enter = {
            val i = runCatching { index() }.getOrDefault(-1)
            val visible = i >= 0 && runCatching { state.layoutInfo.visibleItemsInfo.any { it.index == i } }.getOrDefault(false)
            // "visível" no layoutInfo não garante que o Modifier.focusRequester já esteja ligado ao item
            // (lista trocada/rolada antes da recomposição, item saindo da tela). Se o requester não estiver
            // ligado, o Compose lança "FocusRequester is not initialized" dentro do dispatchKeyEvent e fecha o app.
            if (visible && requester.isAttachedToNode()) requester else FocusRequester.Default
        }
    }

/**
 * true se algum Modifier.focusRequester(this) está ligado agora na composição.
 * Lê a lista interna de nós do FocusRequester (getter público no bytecode; minify desligado).
 * Se não der para ler, devolve true (mantém o comportamento anterior).
 */
internal fun FocusRequester.isAttachedToNode(): Boolean = runCatching {
    val nodes = focusNodesGetter.invoke(this) ?: return@runCatching true
    (nodes.javaClass.getMethod("isNotEmpty").invoke(nodes) as? Boolean) ?: true
}.getOrDefault(true)

private val focusNodesGetter: java.lang.reflect.Method by lazy {
    FocusRequester::class.java.getMethod("getFocusRequesterNodes\$ui_release").apply { isAccessible = true }
}

/** Índice "lazy" da categoria na coluna da TV ao vivo: 0 Favoritos, 1 Recentes, 2 Todos, 3.. grupos. */
fun liveCategoryLazyIndex(filter: String, fav: String, rec: String, all: String, categories: List<String>): Int = when (filter) {
    fav -> 0
    rec -> 1
    all -> 2
    else -> categories.indexOf(filter).let { if (it < 0) -1 else it + 3 }
}
