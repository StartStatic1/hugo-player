package com.hugo.player.data

import com.hugo.player.data.db.SeriesTwinEntity
import android.content.Context
import com.hugo.player.data.db.CategoryEntity
import com.hugo.player.data.db.ChannelEntity
import com.hugo.player.data.db.HugoDatabase
import com.hugo.player.data.db.SeriesSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import android.util.JsonReader
import android.util.JsonToken
import java.net.URL

object SeriesParser {
    data class Info(val seriesName: String, val season: Int, val episode: Int?)
    private val patterns = listOf(
        Regex("(.+?)[\\s._-]*[Ss](\\d{1,2})[\\s._-]*[Ee](\\d{1,3})"),
        Regex("(.+?)\\s+(\\d{1,2})x(\\d{1,3})\\b"),
        Regex("(.+?)\\s*[Tt]emp(?:orada)?\\.?\\s*(\\d{1,2})\\s*[Ee]p(?:is[oó]dio)?\\.?\\s*(\\d{1,3})"),
        Regex("(.+?)\\s*[Ss]eason\\s*(\\d{1,2})\\s*[Ee]pisode\\s*(\\d{1,3})"),
    )
    private val seasonOnly = Regex("(.+?)\\s*(?:[Tt]emp(?:orada)?\\.?|[Ss]eason)\\s*(\\d{1,2})")
    private fun clean(s: String) = s.trim().trimEnd('-', '_', '|', ':', '.', ' ').trim()
    fun parse(name: String): Info? {
        for (p in patterns) {
            val m = p.find(name) ?: continue
            val series = clean(m.groupValues[1])
            if (series.isEmpty()) continue
            return Info(series, m.groupValues[2].toIntOrNull() ?: 1, m.groupValues[3].toIntOrNull())
        }
        seasonOnly.find(name)?.let { m ->
            val series = clean(m.groupValues[1])
            if (series.isNotEmpty()) return Info(series, m.groupValues[2].toIntOrNull() ?: 1, null)
        }
        return null
    }
}

private fun JsonReader.nextStringOrNull(): String? =
    if (peek() == JsonToken.NULL) { nextNull(); null } else nextString()
private fun JsonReader.nextIntOrNull(): Int? =
    if (peek() == JsonToken.NULL) { nextNull(); null } else nextInt()

class CatalogRepository(context: Context) {
    private val db = HugoDatabase.get(context)
    private val dao = db.channelDao()
    /** trabalho pesado fora do caminho da tela (dedup/gemeos quando ainda nao calculados) */
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Playlists sincronizando agora (a Home abre no 1º lote e precisa saber que filmes/séries ainda vêm). */
    private val _syncing = MutableStateFlow<Set<String>>(emptySet())
    val syncing: StateFlow<Set<String>> = _syncing.asStateFlow()
    /** Último erro amigável (sem termos técnicos) por playlist, exibido na Home se a lista continuar vazia. */
    private val _lastSyncError = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastSyncError: StateFlow<Map<String, String>> = _lastSyncError.asStateFlow()
    /** Sobe a cada etapa gravada e no fim: telas recarregam contagens sem depender de Atualizar. */
    private val _catalogVersion = MutableStateFlow(0)
    val catalogVersion: StateFlow<Int> = _catalogVersion.asStateFlow()
    private fun bumpCatalog() { _catalogVersion.update { it + 1 } }

    companion object {
        const val PAGE_SIZE = 100
        // compiladas 1x (antes eram 3 Regex novas por linha: ~240 mil numa lista grande, deixava "Organizando" lento)
        private val RX_GROUP = Regex("group-title=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        private val RX_LOGO = Regex("tvg-logo=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        private val RX_TVGID = Regex("tvg-id=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        private val RX_TVGNAME = Regex("tvg-name=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        /** valor que nunca é nome de categoria (a lista NOT IN nunca fica vazia) */
        private const val NO_GROUP = "\u0001__hugo_none__"

        @Volatile private var instance: CatalogRepository? = null
        fun init(context: Context) {
            if (instance == null) instance = CatalogRepository(context.applicationContext)
        }
        fun get(context: Context): CatalogRepository =
            instance ?: CatalogRepository(context.applicationContext).also { instance = it }
        fun clearAll() {}

        /** Tamanho real da lista guardada no aparelho (banco hugo.db + arquivos auxiliares do SQLite). */
        fun storageBytes(context: Context): Long {
            val base = context.applicationContext.getDatabasePath(HugoDatabase.FILE_NAME)
            return listOf("", "-wal", "-shm", "-journal").sumOf { java.io.File(base.path + it).takeIf { f -> f.exists() }?.length() ?: 0L }
        }
    }

    /** "Limpar" das Configurações: apaga a lista guardada (canais, filmes, séries); baixa de novo ao abrir a playlist. */
    suspend fun clearLocalCatalog() = withContext(Dispatchers.IO) {
        db.clearAllTables()
        genPrefs.edit().clear().commit()
        ProviderMemory.clearAll(appContext)
        twinsReady.clear()
        dedupReady.clear()
    }

    /**
     * Atualizar uma lista que já está no aparelho: a nova é gravada com outra chave ("id\u0001g<hora>") e,
     * no fim, só troca o ponteiro (prefs) para ela — instantâneo, mesmo com 400 mil itens. A antiga é apagada
     * depois, aos poucos, em segundo plano. (0.5.62 regravava todas as linhas numa transação só: numa lista enorme
     * a TV ficava minutos parada em "Pronto!".) Se cair no meio, a lista antiga continua inteira.
     */
    private val genPrefs = context.applicationContext.getSharedPreferences("hugo_catalog_gen", Context.MODE_PRIVATE)
    /** chave real das linhas da lista no banco */
    private fun k(playlistId: String): String = genPrefs.getString(playlistId, null) ?: playlistId
    private fun realId(key: String) = key.substringBefore('\u0001')
    private fun List<ChannelEntity>.r(): List<ChannelEntity> = map { if ('\u0001' in it.playlistId) it.copy(playlistId = realId(it.playlistId)) else it }
    private fun List<CategoryEntity>.rc(): List<CategoryEntity> = map { if ('\u0001' in it.playlistId) it.copy(playlistId = realId(it.playlistId)) else it }

    /** apaga as linhas de uma chave em pedaços pequenos (não trava o banco nem a tela) */
    private fun deleteKeyChunked(key: String) {
        val w = db.openHelper.writableDatabase
        listOf("channels", "categories", "series_twins").forEach { t ->
            while (true) {
                val n = w.compileStatement("DELETE FROM $t WHERE rowid IN (SELECT rowid FROM $t WHERE playlistId = ? LIMIT 5000)")
                    .use { it.bindString(1, key); it.executeUpdateDelete() }
                if (n <= 0) break
            }
        }
    }

    /** sobras (lista antiga já trocada ou atualização interrompida) desta playlist, em segundo plano */
    private fun cleanupOld(playlistId: String, keep: Set<String>) {
        cleanupScope.launch {
            cleanupLock.withLock {
                runCatching {
                    val current = k(playlistId)
                    dao.playlistKeys().filter { realId(it) == playlistId && it != current && it !in keep }
                        .forEach { deleteKeyChunked(it) }
                }.onFailure { android.util.Log.w("Hugo", "limpeza da lista antiga falhou", it) }
            }
        }
    }
    private val cleanupScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val cleanupLock = kotlinx.coroutines.sync.Mutex()

    private val maxClientM3uBytes = 150L * 1024 * 1024

    private fun extractExtinfName(extinf: String): String = extinfName(extinf)

    private fun classifyType(name: String, group: String, url: String): String {
        val u = url.lowercase()
        val g = group.lowercase()
        val n = name.lowercase()

        when {
            "/series/" in u -> return "series"
            "/movie/" in u || "/movies/" in u -> return "movie"
            "/live/" in u -> return "live"
        }

        if (SeriesParser.parse(name) != null) return "series"

        val seriesKeys = listOf(
            "serie", "series", "seriados", "temporada", "season", "novela", "novelas",
            "dorama", "anime", "animes", "tv shows", "tvshows", "minisserie", "minissérie",
        )
        val movieKeys = listOf(
            "filme", "filmes", "movie", "movies", "vod", "cinema", "lancamento", "lançamento",
            "documentario", "documentário",
        )
        val liveKeys = listOf(
            "canal", "canais", "live", "ao vivo", "aovivo", "noticias", "notícias",
            "esporte", "esportes", "channels", "abertos", "ppv",
        )

        val gNorm = g.removePrefix("s • ").removePrefix("f • ").removePrefix("c • ").trim()
        val gFull = "$g $gNorm"

        if (seriesKeys.any { it in gFull || it in n }) return "series"
        if (g.startsWith("s ") || g.startsWith("s•") || g.startsWith("s •") || g.startsWith("s-")) return "series"
        if (g.startsWith("f ") || g.startsWith("f•") || g.startsWith("f •") || g.startsWith("f-")) return "movie"
        if (g.startsWith("c ") || g.startsWith("c•") || g.startsWith("c •") || g.startsWith("c-")) return "live"

        if (movieKeys.any { it in gFull }) return "movie"
        if (liveKeys.any { it in gFull }) return "live"

        if (".mp4" in u || ".mkv" in u || ".avi" in u || ".m4v" in u) return "movie"
        if (".m3u8" in u || u.endsWith(".ts") || "/ts" in u) return "live"
        return "live"
    }

    /** itens salvos por vez no banco (cada lote = 1 transação do Room) */
    private val BATCH = 5000

    suspend fun syncPlaylist(
        playlistId: String,
        playlistUrl: String,
        onProgress: (String) -> Unit = {},
        onFraction: (Float?) -> Unit = {},
        /** chamado uma vez, assim que o 1º lote de itens está salvo (dá para abrir a lista já) */
        onFirstBatch: () -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        com.hugo.player.vpn.VpnManager.init(appContext)
        onProgress("Conectando ao servidor...")
        onFraction(null)
        _lastSyncError.update { it - playlistId }
        _syncing.update { it + playlistId }
        val cur = k(playlistId)
        val fresh = dao.hasChannels(cur)
        val target = if (fresh) playlistId + "\u0001g" + System.currentTimeMillis() else cur
        var wrote = true
        SyncDiagnostic.begin(playlistId)
        try {
            wrote = syncInto(playlistId, target, playlistUrl, onProgress, onFraction, onFirstBatch)
            if (!wrote) {
                // 304: a lista do provedor não mudou; a atual fica e só a validade renova
                // (quem chama marca a sincronização). O alvo vazio é limpo em segundo plano.
                if (target != cur) cleanupOld(playlistId, emptySet())
            } else if (target != cur) {
                onProgress("Finalizando...")
                // troca instantânea: só o ponteiro (commit síncrono antes de seguir)
                genPrefs.edit().putString(playlistId, target).commit()
                cleanupOld(playlistId, setOf(target))
            }
        } catch (e: Throwable) {
            _syncing.update { it - playlistId }; bumpCatalog()
            if (target != cur) cleanupOld(playlistId, emptySet())
            val shown = when {
                e is OutOfMemoryError -> Exception("pouca memória no aparelho para organizar esta lista")
                e is android.database.sqlite.SQLiteFullException -> Exception("pouco espaço livre no aparelho para guardar esta lista")
                else -> e
            }
            // diagnóstico persistente (sem link/credencial): Configurações > Diagnóstico
            runCatching { SyncDiagnostic.recordError(appContext, playlistId, playlistUrl, shown) }
            val friendly = friendlyUserSyncError(shown)
            _lastSyncError.update { it + (playlistId to friendly) }
            throw Exception(friendly, shown)
        }
        // junção dublado/legendado e repetidos é sempre no aparelho, qualquer que seja a
        // origem (Xtream direto, M3U local ou servidor). No 304 a lista é a mesma: as
        // marcas já calculadas continuam valendo, sem recalcular.
        if (wrote) invalidateSeriesTwins(playlistId)
        onProgress("Juntando repetidos..."); ensureDedup(playlistId)
        SyncDiagnostic.clear(appContext, playlistId)
        _lastSyncError.update { it - playlistId }
        _syncing.update { it - playlistId }; bumpCatalog()
        onFraction(1f)
    }

    /** true = gravou lista nova no alvo; false = provedor respondeu 304 (sem mudança, manter a atual). */
    private suspend fun syncInto(
        playlistId: String,
        target: String,
        playlistUrl: String,
        onProgress: (String) -> Unit,
        onFraction: (Float?) -> Unit,
        onFirstBatch: () -> Unit,
    ): Boolean {
        // Xtream: primeiro direto do aparelho pela player_api (o provedor costuma bloquear
        // o IP da VPS; do aparelho ele responde e a lista vem organizada, sem M3U gigante).
        // Se o direto falhar (403/erro/vazio), cai no fluxo de sempre: servidor -> M3U local
        // (com reserva VPN/relay). Exceção: 429 — esgotadas as tentativas com espera, NÃO
        // responde baixando o M3U completo nem pedindo ao servidor nesta tentativa (só
        // pioraria o limite); a lista antiga fica intacta e o usuário tenta depois.
        if (XtreamGroups.apiUrl(playlistUrl, "x") != null) {
            // bloqueio recente (403/451 no direto): não martela o provedor de novo;
            // vai direto ao servidor -> M3U local (VPN/relay) até o prazo vencer
            if (ProviderMemory.directBlocked(appContext, playlistId, playlistUrl)) {
                SyncDiagnostic.note(playlistId, "Xtream direto (player_api)", "pulado: bloqueio 403/451 recente neste provedor")
                android.util.Log.i("Hugo", "lista direta pulada: bloqueio recente neste provedor")
                onProgress("Tentando pelo servidor...")
                onFraction(null)
            } else {
                val directTotal = syncXtreamDirect(playlistId, target, playlistUrl, onProgress, onFraction, onFirstBatch)
                if (directTotal != null) {
                    SyncDiagnostic.note(playlistId, "Xtream direto (player_api)", "ok · $directTotal itens")
                    ProviderMemory.clearDirectBlock(appContext, playlistId, playlistUrl)
                    saveAccountLocal(playlistId, playlistUrl)
                    onProgress("Pronto! $directTotal itens")
                    return true
                }
                onProgress("Tentando carregar pelo servidor...")
                onFraction(null)
            }
        }

        // Servidor (VPS). Download local só em 403/bloqueio.
        // só o id da playlist + aparelho: o servidor usa o link guardado (sem usuário/senha na URL)
        val identity = DeviceIdentity.get(appContext)
        val endpoint = "${HugoApi.baseUrl}/channels?playlistId=${HugoApi.enc(playlistId)}&limit=80000"
        val conn = com.hugo.player.net.HugoApiNet.open(URL(endpoint), HugoApi.baseUrl)
        conn.setRequestProperty("x-device-id", identity.deviceId)
        conn.setRequestProperty("x-device-key", identity.deviceKey)
        conn.connectTimeout = 30000
        conn.readTimeout = 180000

        try {
            val code = conn.responseCode
            if (code in 200..299) {
                SyncDiagnostic.note(playlistId, "Servidor Hugo", "ok · HTTP $code")
                onProgress("Lendo lista do servidor...")
                onFraction(0.05f)
                dao.deleteChannels(target); dao.deleteCategories(target)
                if ('\u0001' !in target) invalidateSeriesTwins(playlistId)
                // total real (servidor novo manda no cabeçalho e antes da lista no JSON)
                val headerTotal = conn.getHeaderField("X-Hugo-Total")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
                val total = parseServerJson(conn.inputStream, target, onProgress, onFraction, headerTotal, onFirstBatch, accountId = playlistId)
                onProgress("Pronto! $total itens")
                return true
            }

            val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val apiErr = Regex("\"error\"\\s*:\\s*\"([^\"]+)\"").find(err)?.groupValues?.get(1)
            SyncDiagnostic.note(playlistId, "Servidor Hugo", "HTTP $code${apiErr?.let { " · $it" } ?: ""}")
            val is403 = apiErr == "upstream_403" || code == 403 ||
                (apiErr?.startsWith("upstream_") == true && apiErr.contains("403"))

            // servidor não achou a playlist deste aparelho: baixa direto no aparelho (sem mandar o link ao servidor)
            val notOnServer = apiErr == "playlist_not_found" || apiErr == "invalid_credentials" || apiErr == "playlist_not_registered"
            if (!is403 && !notOnServer && apiErr != "empty_playlist" && apiErr != "upstream_html_block" && code !in listOf(502, 504)) {
                throw Exception(
                    when {
                        apiErr == "timeout" || code == 504 -> "A lista demorou muito para responder. Tente novamente em instantes."
                        apiErr?.startsWith("upstream_") == true ->
                            providerHttpMessage(apiErr.removePrefix("upstream_").toIntOrNull() ?: code)
                        else -> "HTTP $code"
                    }
                )
            }
        } catch (e: Exception) {
            if (e.message?.contains("connection abort", ignoreCase = true) == true ||
                e.message?.contains("Software caused", ignoreCase = true) == true ||
                e is java.net.SocketTimeoutException ||
                e is java.io.IOException && e.message?.contains("abort", ignoreCase = true) == true) {
                SyncDiagnostic.note(playlistId, "Servidor Hugo", "conexão caiu no meio (${e.javaClass.simpleName}); tentando direto no aparelho")
                // connection dropped mid-transfer — fall through to local
            } else throw e
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }

        onProgress("Baixando a lista diretamente no aparelho...")
        val total = importM3uFullyLocal(target, playlistUrl, onProgress, onFraction)
        if (total == null) {
            onProgress("A lista não mudou desde a última atualização.")
            return false
        }
        saveAccountLocal(playlistId, playlistUrl)
        onProgress("Pronto! $total itens")
        return true
    }

    /**
     * Lista Xtream direto do aparelho, ação por ação em sequência (categorias e itens de
     * canais, filmes e séries), gravando em lotes de [BATCH]. Devolve o total gravado, ou
     * null se o direto falhou/vazio (quem chama cai no servidor -> M3U local).
     * [XtreamDirect.RateLimitedException] sobe: 429 não vira download de M3U.
     * O alvo só é apagado depois da 1ª resposta boa; se falhar no meio, a reserva
     * (servidor/M3U) apaga e regrava o mesmo alvo, sem misturar as duas listas.
     */
    private suspend fun syncXtreamDirect(
        playlistId: String,
        target: String,
        playlistUrl: String,
        onProgress: (String) -> Unit,
        onFraction: (Float?) -> Unit,
        onFirstBatch: () -> Unit,
    ): Int? {
        val creds = XtreamDirect.creds(playlistUrl) ?: return null
        // fonte já conhecida como "só com IP do país": liga a VPN antes (igual ao M3U local)
        val vpn = com.hugo.player.vpn.VpnManager
        if (vpn.ensureForSource(realId(playlistId))) onProgress("VPN ${vpn.activeCountry.value} ligada")
        // (tipo, ação categorias, ação itens, rótulo, fração inicial, fração final da etapa)
        val stages = listOf(
            Stage("live", "get_live_categories", "get_live_streams", "canais", 0.05f, 0.40f),
            Stage("movie", "get_vod_categories", "get_vod_streams", "filmes", 0.40f, 0.75f),
            Stage("series", "get_series_categories", "get_series", "séries", 0.75f, 0.95f),
        )
        // contagens da lista anterior: etapa que tinha conteúdo e volta zerada é falha, não lista vazia
        val previous = stages.associate { it.type to runCatching { dao.countByType(k(playlistId), it.type) }.getOrDefault(0) }
        var total = 0
        var position = 0
        var firstBatchDone = false
        val counts = LinkedHashMap<String, Int>()
        try {
            for (stage in stages) {
                onProgress("Buscando ${stage.label} direto no aparelho..." + countsSuffix(counts))
                onFraction(stage.from)
                val catNames = XtreamDirect.fetch(playlistUrl, stage.catAction) { r -> parseXtreamCategories(r) }
                if (total == 0 && counts.isEmpty()) {
                    // 1ª resposta boa: agora sim apaga o alvo e começa a gravar
                    dao.deleteChannels(target); dao.deleteCategories(target)
                    if ('\u0001' !in target) invalidateSeriesTwins(playlistId)
                }
                val groupCounts = LinkedHashMap<String, Int>()
                var stageTotal = 0
                // Provedor às vezes responde a etapa vazia numa chamada e cheia na seguinte
                // (foi o "0 filmes/0 séries" do teste): se há categorias mas nenhum item,
                // tenta de novo antes de aceitar — nunca grava parcial como completo.
                var attempt = 0
                while (true) {
                attempt++
                groupCounts.clear(); stageTotal = 0
                XtreamDirect.fetch(playlistUrl, stage.itemAction) { r ->
                    val batch = ArrayList<ChannelEntity>(BATCH)
                    suspend fun flush() {
                        if (batch.isEmpty()) return
                        dao.insertChannels(batch.toList())
                        batch.clear()
                        if (!firstBatchDone) { firstBatchDone = true; runCatching { onFirstBatch() } }
                    }
                    parseXtreamItems(r, stage.type, target, creds, catNames) { entity ->
                        batch.add(entity)
                        groupCounts[entity.group] = (groupCounts[entity.group] ?: 0) + 1
                        stageTotal++
                        if (stageTotal % 5000 == 0) {
                            onProgress("Buscando ${stage.label} direto no aparelho... $stageTotal" + countsSuffix(counts))
                        }
                        if (batch.size >= BATCH) flush()
                    }
                    flush()
                }
                if (stageTotal > 0 || (catNames.isEmpty() && (previous[stage.type] ?: 0) == 0)) break
                if (attempt >= 3) throw Exception("etapa ${stage.label} vazia com ${catNames.size} categorias")
                android.util.Log.w("Hugo", "lista direta ${stage.type}: vazia com categorias, nova tentativa $attempt")
                onProgress("Provedor devolveu ${stage.label} vazio. Tentando de novo...")
                kotlinx.coroutines.delay(1_500L * attempt)
                }
                bumpCatalog()
                counts[stage.type] = stageTotal
                total += stageTotal
                position = insertXtreamCategories(target, stage.type, catNames, groupCounts, position)
                onFraction(stage.to)
                android.util.Log.i("Hugo", "lista direta ${stage.type}: $stageTotal itens, ${groupCounts.size} categorias")
            }
        } catch (e: XtreamDirect.RateLimitedException) {
            SyncDiagnostic.note(playlistId, "Xtream direto (player_api)", "HTTP 429 · limite de pedidos/conexões")
            throw e
        } catch (e: XtreamDirect.HtmlResponseException) {
            SyncDiagnostic.note(playlistId, "Xtream direto (player_api)", "HTTP 200 · respondeu página HTML em vez de JSON")
            return null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: android.database.sqlite.SQLiteFullException) {
            throw e // sem espaço: a reserva também não cabe; syncPlaylist traduz a mensagem
        } catch (e: Exception) {
            // só tipo/código/classe no log — nunca URL nem credencial
            val code = (e as? XtreamDirect.HttpException)?.code
            if (code != null && ProviderMemory.isBlockCode(code)) {
                ProviderMemory.markDirectBlocked(appContext, playlistId, playlistUrl)
            }
            SyncDiagnostic.note(
                playlistId, "Xtream direto (player_api)",
                if (code != null) providerHttpMessage(code) else "${e.javaClass.simpleName}: ${e.message ?: "falha"}",
            )
            android.util.Log.w("Hugo", "lista direta falhou (${e.javaClass.simpleName}${code?.let { " HTTP $it" } ?: ""}, $total itens lidos); caindo no servidor/M3U")
            return null
        }
        if (total == 0) {
            SyncDiagnostic.note(playlistId, "Xtream direto (player_api)", "respondeu vazio")
            android.util.Log.w("Hugo", "lista direta vazia; caindo no servidor/M3U")
            return null
        }
        if (!firstBatchDone) runCatching { onFirstBatch() }
        onProgress("Lista direta pronta: " + countsSuffix(counts).removePrefix(" (").removeSuffix(")"))
        return total
    }

    private data class Stage(
        val type: String, val catAction: String, val itemAction: String,
        val label: String, val from: Float, val to: Float,
    )

    private fun countsSuffix(counts: Map<String, Int>): String {
        if (counts.isEmpty()) return ""
        val labels = mapOf("live" to "canais", "movie" to "filmes", "series" to "séries")
        return " (" + counts.entries.joinToString(" · ") { "${labels[it.key] ?: it.key}: ${it.value}" } + ")"
    }

    /** [{category_id, category_name}] -> id -> nome, na ordem da API. */
    private fun parseXtreamCategories(reader: JsonReader): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw Exception("categorias: resposta inesperada")
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue }
            reader.beginObject()
            var id: String? = null
            var name: String? = null
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "category_id" -> id = reader.nextScalarOrNull()
                    "category_name" -> name = reader.nextScalarOrNull()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            val n = name?.trim()?.takeIf { it.isNotEmpty() }
            if (id != null && n != null) out.putIfAbsent(id.trim(), n)
        }
        reader.endArray()
        return out
    }

    /**
     * Itens de uma ação (get_live_streams/get_vod_streams/get_series) em streaming:
     * chama [emit] por item válido. Grupo = nome da categoria do category_id
     * ("Categoria N" se o painel não listou a categoria; "Outros" sem category_id —
     * mesmo critério do servidor, para a categoria abrir com os itens dentro).
     */
    private suspend fun parseXtreamItems(
        reader: JsonReader,
        type: String,
        target: String,
        creds: XtreamDirect.Creds,
        catNames: Map<String, String>,
        emit: suspend (ChannelEntity) -> Unit,
    ) {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw Exception("itens $type: resposta inesperada")
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue }
            reader.beginObject()
            var name: String? = null
            var streamId: String? = null
            var seriesId: String? = null
            var icon: String? = null
            var cover: String? = null
            var categoryId: String? = null
            var epgId: String? = null
            var containerExt: String? = null
            var directSource: String? = null
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "name" -> name = reader.nextScalarOrNull()
                    "stream_id" -> streamId = reader.nextScalarOrNull()
                    "series_id" -> seriesId = reader.nextScalarOrNull()
                    "stream_icon" -> icon = reader.nextScalarOrNull()
                    "cover" -> cover = reader.nextScalarOrNull()
                    "category_id" -> categoryId = reader.nextScalarOrNull()
                    "epg_channel_id" -> epgId = reader.nextScalarOrNull()
                    "container_extension" -> containerExt = reader.nextScalarOrNull()
                    "direct_source" -> directSource = reader.nextScalarOrNull()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            val cat = categoryId?.trim().orEmpty()
            val group = catNames[cat] ?: if (cat.isEmpty()) "Outros" else "Categoria $cat"
            val entity = when (type) {
                "live" -> {
                    val id = streamId?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
                    val url = when {
                        id != null -> creds.liveUrl(id, directSource)
                        else -> XtreamDirect.imgOrNull(directSource) ?: continue
                    }
                    ChannelEntity(
                        name = name?.trim()?.takeIf { it.isNotEmpty() } ?: "Canal ${id ?: ""}".trim(),
                        url = url, logo = XtreamDirect.imgOrNull(icon), group = group, type = "live",
                        playlistId = target, epgId = epgId?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }
                "movie" -> {
                    val id = streamId?.trim()?.takeIf { it.isNotEmpty() && it != "0" } ?: continue
                    ChannelEntity(
                        name = name?.trim()?.takeIf { it.isNotEmpty() } ?: "Filme $id",
                        url = creds.movieUrl(id, containerExt),
                        logo = XtreamDirect.imgOrNull(icon) ?: XtreamDirect.imgOrNull(cover),
                        group = group, type = "movie", playlistId = target,
                    )
                }
                else -> { // series: uma linha por série; episódios vêm do get_series_info ao abrir
                    val id = seriesId?.trim()?.takeIf { it.isNotEmpty() && it != "0" } ?: continue
                    val seriesName = name?.trim()?.takeIf { it.isNotEmpty() } ?: "Série $id"
                    ChannelEntity(
                        name = seriesName, url = "xtream://series/$id",
                        logo = XtreamDirect.imgOrNull(cover) ?: XtreamDirect.imgOrNull(icon),
                        group = group, type = "series", playlistId = target, seriesName = seriesName,
                    )
                }
            }
            emit(entity)
        }
        reader.endArray()
    }

    /**
     * Categorias do tipo com contagem real e position: primeiro as da API (na ordem dela,
     * só as que têm item), depois grupos que só apareceram nos itens. Devolve a próxima position.
     */
    private suspend fun insertXtreamCategories(
        target: String,
        type: String,
        catNames: Map<String, String>,
        groupCounts: Map<String, Int>,
        startPosition: Int,
    ): Int {
        val rows = ArrayList<CategoryEntity>()
        var pos = startPosition
        val listed = HashSet<String>()
        for (name in catNames.values) {
            if (!listed.add(name)) continue
            val count = groupCounts[name] ?: 0
            if (count > 0) rows.add(CategoryEntity(name = name, count = count, type = type, playlistId = target, position = pos++))
        }
        for ((name, count) in groupCounts) {
            if (name !in listed) rows.add(CategoryEntity(name = name, count = count, type = type, playlistId = target, position = pos++))
        }
        rows.chunked(500).forEach { dao.insertCategories(it) }
        return pos
    }

    private suspend fun parseServerJson(
        input: java.io.InputStream,
        playlistId: String,
        onProgress: (String) -> Unit,
        onFraction: (Float?) -> Unit,
        knownTotal: Int? = null,
        onFirstBatch: () -> Unit = {},
        accountId: String = playlistId,
    ): Int {
        val reader = JsonReader(input.bufferedReader())
        reader.isLenient = true
        val channels = ArrayList<ChannelEntity>(BATCH)
        var total = 0
        var realTotal: Int? = knownTotal
        var firstBatchDone = false
        var estimated = knownTotal ?: 50000
        var account: Pair<Long?, Boolean>? = null
        // categorias do servidor: gravadas logo e conferidas no fim com os grupos dos itens (CategoryReconcile)
        val serverCats = ArrayList<CategoryReconcile.Cat>()
        val itemCounts = LinkedHashMap<String, Int>()
        try {
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "total" -> {
                        val t = reader.nextIntOrNull()
                        if (realTotal == null && t != null && t > 0) { realTotal = t; estimated = t }
                    }
                    "channels" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            reader.beginObject()
                            var name = "Canal"
                            var url = ""
                            var logo: String? = null
                            var group = "Outros"
                            var type = "live"
                            var seriesName: String? = null
                            var season: Int? = null
                            var episode: Int? = null
                            var epgId: String? = null
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "name" -> name = reader.nextStringOrNull() ?: "Canal"
                                    "url" -> url = reader.nextStringOrNull() ?: ""
                                    "logo" -> logo = reader.nextStringOrNull()
                                    "group" -> group = reader.nextStringOrNull() ?: "Outros"
                                    "type" -> type = reader.nextStringOrNull() ?: "live"
                                    "seriesName" -> seriesName = reader.nextStringOrNull()
                                    "season" -> season = reader.nextIntOrNull()
                                    "episode" -> episode = reader.nextIntOrNull()
                                    "epgId" -> epgId = reader.nextStringOrNull()?.takeIf { it.isNotBlank() }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            if (url.isBlank()) continue
                            if (seriesName == null && type == "series") {
                                SeriesParser.parse(name)?.let {
                                    seriesName = it.seriesName
                                    season = season ?: it.season
                                    episode = episode ?: it.episode
                                }
                            }
                            channels.add(
                                ChannelEntity(
                                    id = 0L, name = name, url = url, logo = logo, group = group,
                                    type = type, playlistId = playlistId,
                                    seriesName = seriesName, season = season, episode = episode,
                                    epgId = if (type == "live") epgId else null,
                                )
                            )
                            val ck = CategoryReconcile.key(type, group)
                            itemCounts[ck] = (itemCounts[ck] ?: 0) + 1
                            total++
                            if (total % 1000 == 0) {
                                val rt = realTotal
                                if (rt != null) {
                                    val f = (total.toFloat() / rt).coerceIn(0.05f, 0.99f)
                                    onProgress("Carregando lista... ${(f * 100).toInt()}% ($total de $rt itens)")
                                    onFraction(f)
                                } else {
                                    val pct = ((total.toFloat() / estimated).coerceIn(0.05f, 0.95f) * 100).toInt()
                                    onProgress("Lendo lista... $pct% ($total itens)")
                                    onFraction((total.toFloat() / estimated).coerceIn(0.05f, 0.95f))
                                }
                            }
                            if (channels.size >= BATCH) {
                                dao.insertChannels(channels.toList())
                                channels.clear()
                                if (!firstBatchDone) { firstBatchDone = true; runCatching { onFirstBatch() } }
                            }
                        }
                        reader.endArray()
                    }
                    "categories" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            reader.beginObject()
                            var cname = "Outros"
                            var ccount = 0
                            var ctype = "live"
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "name" -> cname = reader.nextString()
                                    "count" -> ccount = reader.nextInt()
                                    "type" -> ctype = reader.nextString()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            serverCats.add(CategoryReconcile.Cat(ctype, cname, ccount))
                        }
                        reader.endArray()
                        // já grava (o servidor manda antes dos canais: dá para abrir a lista enquanto carrega)
                        if (serverCats.isNotEmpty()) dao.insertCategories(serverCats.mapIndexed { i, c ->
                            CategoryEntity(name = c.name, count = c.count, type = c.type, playlistId = playlistId, position = i)
                        })
                    }
                    // vencimento da conta Xtream (null quando a lista veio por M3U)
                    "account" -> {
                        if (reader.peek() == android.util.JsonToken.NULL) reader.nextNull()
                        else {
                            var expIso: String? = null
                            var unlimited = false
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "expiresAt" -> expIso = reader.nextStringOrNull()
                                    "unlimited" -> unlimited = if (reader.peek() == android.util.JsonToken.BOOLEAN) reader.nextBoolean() else { reader.skipValue(); false }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            account = ListExpiry.parseIso(expIso) to unlimited
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        } finally {
            try { reader.close() } catch (_: Exception) {}
            try { input.close() } catch (_: Exception) {}
        }
        if (channels.isNotEmpty()) dao.insertChannels(channels)
        // categoria sem nenhum item com aquele nome (abriria vazia) ou grupo sem categoria: refaz pela lista real
        val fixed = CategoryReconcile.reconcile(serverCats, itemCounts)
        if (fixed != serverCats) {
            if (serverCats.isNotEmpty()) android.util.Log.w("Hugo", "categorias do servidor não batem com os itens: refeitas (${serverCats.size} -> ${fixed.size})")
            dao.deleteCategories(playlistId)
            fixed.mapIndexed { i, c -> CategoryEntity(name = c.name, count = c.count, type = c.type, playlistId = playlistId, position = i) }
                .chunked(500).forEach { dao.insertCategories(it) }
        }
        if (!firstBatchDone && total > 0) runCatching { onFirstBatch() }
        // sem "account" (M3U ou servidor antigo): não marca nada; a conferência leve (ListExpiry.refreshIfStale) resolve
        account?.let { a -> ListExpiry.save(appContext, accountId, a.first, a.second) }
        return total
    }

    /** Lista baixada no aparelho: se for Xtream, pergunta o vencimento direto ao provedor (rápido; falhar não importa). */
    private suspend fun saveAccountLocal(playlistId: String, playlistUrl: String) {
        val u = android.net.Uri.parse(playlistUrl)
        if (u.getQueryParameter("username") == null || u.getQueryParameter("password") == null) ListExpiry.markNotXtream(appContext, playlistId)
        else ListExpiry.fromProvider(appContext, playlistId, playlistUrl)
    }

    class NotAListException : Exception("Não foi possível carregar esta lista. Verifique se ela está ativa ou tente novamente.")

    /** Mensagem simples e amigável para o usuário final (detalhes técnicos ficam só em Ajustes > Diagnóstico). */
    private fun friendlyUserSyncError(e: Throwable): String {
        val msg = e.message.orEmpty()
        return when {
            e is NotAListException || e is XtreamDirect.HtmlResponseException ->
                "Não foi possível carregar esta lista. Verifique se ela está ativa ou tente novamente."
            e is OutOfMemoryError || msg.contains("pouca memória", ignoreCase = true) ->
                "Pouca memória no aparelho para carregar esta lista."
            e is android.database.sqlite.SQLiteFullException || msg.contains("pouco espaço", ignoreCase = true) ->
                "Pouco espaço livre no aparelho para guardar esta lista."
            e is XtreamDirect.RateLimitedException ->
                "Muitas tentativas seguidas. Aguarde um instante e tente novamente."
            e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException ||
                msg.contains("demorou", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
                "A lista demorou muito para responder. Tente novamente em instantes."
            e is java.net.UnknownHostException || e is java.net.ConnectException ||
                com.hugo.player.net.SecureNet.isDnsBlock(e) ->
                "Não foi possível conectar à lista. Verifique sua internet e tente novamente."
            else ->
                "Não foi possível carregar esta lista. Verifique se ela está ativa ou tente novamente."
        }
    }

    /** HTTP de erro do provedor no aparelho; a mensagem explica o código sem expor a URL. */
    class ProviderHttpException(val code: Int) : Exception(providerHttpMessage(code))

    private fun looksLikeM3u(f: java.io.File): Boolean {
        val head = f.inputStream().use { val b = ByteArray(2048); val n = it.read(b); if (n <= 0) "" else String(b, 0, n, Charsets.UTF_8) }
        val t = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return t.startsWith("#EXTM3U", ignoreCase = true) || t.contains("#EXTINF", ignoreCase = true)
    }

    private fun relayWorthy(e: Throwable): Boolean =
        e is NotAListException || com.hugo.player.net.SecureNet.isDnsBlock(e) || e is java.io.IOException ||
            e.message == com.hugo.player.net.SecureNet.BLOCKED_MSG ||
            (e is ProviderHttpException && (e.code == 403 || e.code == 451 || e.code in 500..599)) ||
            Regex("\\((403|451|5\\d\\d)\\)").containsMatchIn(e.message.orEmpty())

    data class Relay(val url: String, val key: String)

    /** Rotas alternativas da lista (Cloudflare Worker), entregues pelo nosso servidor só para aparelhos autenticados. */
    private fun listRelays(): List<Relay> {
        val id = DeviceIdentity.get(appContext)
        val c = com.hugo.player.net.HugoApiNet.open(URL("${HugoApi.baseUrl}/channels/relay"), HugoApi.baseUrl)
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("x-device-id", id.deviceId); c.setRequestProperty("x-device-key", id.deviceKey)
        try {
            if (c.responseCode !in 200..299) return emptyList()
            val arr = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("relays") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { o -> Relay(o.optString("url"), o.optString("key")).takeIf { it.url.startsWith("https://") && it.key.isNotEmpty() } } }
        } finally { c.disconnect() }
    }

    private fun relayRequest(r: Relay, target: String): okhttp3.Request =
        okhttp3.Request.Builder().url(r.url)
            .header("x-hugo-relay", r.key)
            // o link (com usuário/senha) vai num cabeçalho, nunca na URL
            .header("x-hugo-target", android.util.Base64.encodeToString(target.toByteArray(), android.util.Base64.NO_WRAP))
            .header("x-hugo-ua", AppSettings.userAgent)
            .header("Accept-Encoding", "gzip")
            .build()

    /** Total importado, ou null se o provedor respondeu 304 (lista igual à já guardada). */
    private suspend fun importM3uFullyLocal(
        playlistId: String,
        playlistUrl: String,
        onProgress: (String) -> Unit,
        onFraction: (Float?) -> Unit,
    ): Int? {
        val tmp = java.io.File.createTempFile("hugo_m3u_", ".m3u")
        var viaRelay: Relay? = null
        // download condicional: só com lista atual guardada (304 sem lista = tela vazia)
        val sourceId = realId(playlistId)
        val validators = if (dao.hasChannels(k(sourceId))) {
            ProviderMemory.m3uValidators(appContext, sourceId, playlistUrl)
        } else null
        var unchanged = false
        var downloadedValidators: ProviderMemory.Validators? = null
        try {
            fun download(req: okhttp3.Request, conditional: Boolean = false) {
                // DNS seguro (SecureNet): se a operadora bloquear o endereço, resolve pelo Cloudflare/Google
                val call = com.hugo.player.net.SecureNet.client.newBuilder()
                    .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build()
                    .newCall(req)
                val resp = try { call.execute() } catch (e: Exception) {
                    if (com.hugo.player.net.SecureNet.isDnsBlock(e)) throw Exception(com.hugo.player.net.SecureNet.BLOCKED_MSG)
                    throw e
                }
                val conn = object {
                    val contentLengthLong = resp.body?.contentLength() ?: -1L
                    val contentEncoding: String? = resp.header("Content-Encoding")
                    val inputStream: java.io.InputStream get() = resp.body!!.byteStream()
                    fun disconnect() { resp.close() }
                }
                try {
                    val code = resp.code
                    if (code == 304 && conditional) {
                        // sem mudança desde a última vez: mantém a lista guardada
                        unchanged = true
                        return
                    }
                    if (code !in 200..299) throw ProviderHttpException(code)
                    downloadedValidators = ProviderMemory.Validators(resp.header("ETag"), resp.header("Last-Modified"))
                    val len = conn.contentLengthLong
                    if (len > maxClientM3uBytes && conn.contentEncoding.isNullOrBlank()) throw Exception("lista muito grande (${len / 1_000_000} MB)")
                    var written = 0L
                    onProgress("Baixando... 0%")
                    onFraction(0f)
                    var wire = 0L
                    val raw = object : java.io.FilterInputStream(conn.inputStream) {
                        override fun read(): Int = super.read().also { if (it >= 0) wire++ }
                        override fun read(b: ByteArray, off: Int, l: Int): Int = super.read(b, off, l).also { if (it > 0) wire += it }
                    }
                    val gz = conn.contentEncoding?.contains("gzip", ignoreCase = true) == true
                    (if (gz) java.util.zip.GZIPInputStream(raw, 64 * 1024) else raw).use { input ->
                        tmp.outputStream().buffered().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var checkedHead = false
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                if (!checkedHead) {
                                    checkedHead = true
                                    val head = String(buf, 0, minOf(n, 2048), Charsets.UTF_8)
                                    if (XtreamDirect.looksLikeHtml(head)) throw NotAListException()
                                }
                                written += n
                                if (written > maxClientM3uBytes) throw Exception("lista muito grande para o aparelho")
                                out.write(buf, 0, n)
                                if (len > 0 && written % (512 * 1024) < 64 * 1024) {
                                    val pct = ((wire.toFloat() / len) * 100).toInt().coerceIn(0, 99)
                                    onProgress("Baixando... $pct%")
                                    onFraction((wire.toFloat() / len).coerceIn(0f, 0.85f))
                                } else if (len <= 0 && written % (2 * 1024 * 1024) < 64 * 1024) {
                                    onProgress("Baixando... ${wire / 1_000_000} MB" + if (gz) " (compactado)" else "")
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                // tem que ser lista de verdade (provedor que bloqueia costuma mandar a página "Welcome to nginx")
                if (!looksLikeM3u(tmp)) throw NotAListException()
            }
            fun direct(): okhttp3.Request {
                val b = okhttp3.Request.Builder().url(playlistUrl)
                    .header("User-Agent", AppSettings.userAgent)
                    .header("Accept", "*/*")
                    // pede compactado e descompacta aqui (assim o contador mostra o que passa de verdade pela internet)
                    .header("Accept-Encoding", "gzip")
                ProviderMemory.conditionalHeaders(validators).forEach { (k, v) -> b.header(k, v) }
                return b.build()
            }
            val vpn = com.hugo.player.vpn.VpnManager
            // fonte já conhecida como "só com IP do país": liga a VPN antes (evita o 403 de novo)
            if (vpn.ensureForSource(sourceId)) onProgress("VPN ${vpn.activeCountry.value} ligada")
            try {
                try {
                    download(direct(), conditional = validators != null)
                    SyncDiagnostic.note(sourceId, "M3U direto no aparelho", if (unchanged) "HTTP 304 · sem mudança" else "ok")
                } catch (e: ProviderHttpException) {
                    SyncDiagnostic.note(sourceId, "M3U direto no aparelho", providerHttpMessage(e.code))
                    // 403/451 = bloqueio por país/IP: com uma config WireGuard importada, liga a VPN e tenta 1x de novo
                    // sem config importada: baixa a do servidor sozinha (licença/teste ativo)
                    if (!vpn.isGeoBlock(e.code) || vpn.isUp || !vpn.autoEnabled || !vpn.prepareConfig()) throw e
                    android.util.Log.d("HugoVpn", "provedor respondeu ${e.code} no aparelho: tentando com VPN")
                    onProgress("Conectando rota segura para baixar a lista...")
                    if (!vpn.ensureConnected()) {
                        SyncDiagnostic.note(sourceId, "M3U com VPN", "VPN não conectou")
                        throw e
                    }
                    onProgress("VPN ${vpn.activeCountry.value} ligada. Baixando de novo...")
                    // conexões abertas antes do túnel continuam fora dele: descarta para baixar pela VPN
                    vpn.resetConnections()
                    // bloqueio confirmado e VPN ligada (permissão dada): marca a fonte já, para a próxima abertura ligar a VPN antes
                    vpn.rememberRequired(sourceId, vpn.activeCountry.value)
                    try {
                        download(direct(), conditional = validators != null)
                        SyncDiagnostic.note(sourceId, "M3U com VPN", "ok")
                    } catch (retry: Exception) {
                        val retryCode = (retry as? ProviderHttpException)?.code
                        SyncDiagnostic.note(
                            sourceId, "M3U com VPN",
                            if (retryCode != null) providerHttpMessage(retryCode)
                            else "${retry.javaClass.simpleName}: ${retry.message ?: "falha"}",
                        )
                        android.util.Log.d("HugoVpn", "nova tentativa com VPN falhou: ${retry.javaClass.simpleName} ${retry.message}")
                        throw e
                    }
                    android.util.Log.d("HugoVpn", "deu certo com VPN: fonte marcada como ${vpn.activeCountry.value}")
                    vpn.rememberRequired(sourceId, vpn.activeCountry.value)
                }
            } catch (e: Exception) {
                if (e !is ProviderHttpException) {
                    SyncDiagnostic.note(sourceId, "M3U direto no aparelho", if (e is NotAListException) "HTTP 200 · respondeu página HTML em vez de M3U" else "${e.javaClass.simpleName}: ${e.message ?: "falha"}")
                }
                // bloqueou no aparelho (DNS, tempo, conexão, página de bloqueio): tenta a rota alternativa só da lista
                if (!relayWorthy(e)) throw e
                val relays = runCatching { listRelays() }.getOrDefault(emptyList())
                if (relays.isEmpty()) {
                    SyncDiagnostic.note(sourceId, "Rota alternativa", "nenhuma rota disponível")
                    throw e
                }
                onProgress("Tentando outra rota para baixar a lista...")
                var ok = false
                for (r in relays) {
                    try {
                        download(relayRequest(r, playlistUrl)); ok = true; viaRelay = r
                        SyncDiagnostic.note(sourceId, "Rota alternativa", "ok")
                        break
                    } catch (re: Exception) {
                        val relayCode = (re as? ProviderHttpException)?.code
                        SyncDiagnostic.note(
                            sourceId, "Rota alternativa",
                            if (relayCode != null) providerHttpMessage(relayCode)
                            else "${re.javaClass.simpleName}: ${re.message ?: "falha"}",
                        )
                        android.util.Log.w("Hugo", "rota alternativa falhou: ${re.javaClass.simpleName}")
                    }
                }
                if (!ok) throw e
            }
            if (unchanged) {
                android.util.Log.i("Hugo", "M3U sem mudança (304): lista guardada mantida")
                return null
            }
            // o banco ocupa ~1,5x o arquivo da lista: sem espaço o SQLite falha no meio
            val free = appContext.getDatabasePath(HugoDatabase.FILE_NAME).parentFile?.usableSpace ?: Long.MAX_VALUE
            if (free < tmp.length() * 3 / 2 + 30_000_000L) throw Exception("pouco espaço livre no aparelho para guardar esta lista (${free / 1_000_000} MB livres)")
            // M3U de painel Xtream costuma vir com poucas categorias genéricas: pega as de verdade na player_api
            val groups = if (XtreamGroups.apiUrl(playlistUrl, "x") == null) null else {
                onProgress("Organizando categorias...")
                fetchXtreamGroups(playlistUrl, viaRelay)
            }
            onProgress("Organizando... 0%")
            onFraction(0.85f)
            val total = importM3uFullyLocalStreaming(playlistId, tmp, onProgress, onFraction, groups)
            // validadores só depois de importar: se falhar no meio, o próximo download é completo.
            // Via relay não guarda (ETag pode ser do relay, não do provedor).
            if (viaRelay == null) {
                downloadedValidators?.let {
                    ProviderMemory.saveM3uValidators(appContext, sourceId, playlistUrl, it.etag, it.lastModified)
                }
            }
            return total
        } finally {
            tmp.delete()
        }
    }

    /**
     * Categorias + nomes dos itens pela player_api, do aparelho (pela mesma rota que baixou o M3U; a outra se falhar).
     * Qualquer falha: null (fica com os group-title do M3U, como antes).
     */
    private fun fetchXtreamGroups(playlistUrl: String, viaRelay: Relay?): XtreamGroups? {
        val client = com.hugo.player.net.SecureNet.client.newBuilder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build()
        val relays by lazy { runCatching { listRelays() }.getOrDefault(emptyList()) }
        fun request(url: String, relay: Relay?): okhttp3.Request =
            if (relay != null) relayRequest(relay, url)
            else okhttp3.Request.Builder().url(url)
                .header("User-Agent", AppSettings.userAgent).header("Accept", "*/*").header("Accept-Encoding", "gzip").build()
        fun <T> read(url: String, parse: (JsonReader) -> T): T? {
            val routes = if (viaRelay != null) listOf<Relay?>(viaRelay, null) else listOf<Relay?>(null) + relays
            for (r in routes) {
                try {
                    client.newCall(request(url, r)).execute().use { resp ->
                        if (resp.code !in 200..299) throw Exception("HTTP ${resp.code}")
                        val raw = resp.body!!.byteStream()
                        val gz = resp.header("Content-Encoding")?.contains("gzip", ignoreCase = true) == true
                        val input = if (gz) java.util.zip.GZIPInputStream(raw, 64 * 1024) else raw
                        val reader = JsonReader(input.bufferedReader(Charsets.UTF_8)).apply { isLenient = true }
                        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw Exception("not_array")
                        return parse(reader)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("Hugo", "player_api no aparelho falhou: ${e.javaClass.simpleName}")
                }
            }
            return null
        }
        fun JsonReader.scalar(): String? = when (peek()) {
            JsonToken.STRING, JsonToken.NUMBER -> nextString()
            JsonToken.BOOLEAN -> nextBoolean().toString()
            JsonToken.NULL -> { nextNull(); null }
            else -> { skipValue(); null }
        }
        /** [{a:..., b:...}] -> chama [each] com os 2 campos pedidos */
        fun eachPair(r: JsonReader, a: String, b: String, each: (String?, String?) -> Unit) {
            r.beginArray()
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                r.beginObject()
                var va: String? = null; var vb: String? = null
                while (r.hasNext()) {
                    when (r.nextName()) { a -> va = r.scalar(); b -> vb = r.scalar(); else -> r.skipValue() }
                }
                r.endObject()
                each(va, vb)
            }
            r.endArray()
        }
        return try {
            val g = XtreamGroups()
            for ((type, catAction, itemAction) in XtreamGroups.ACTIONS) {
                val catUrl = XtreamGroups.apiUrl(playlistUrl, catAction) ?: return null
                val itemUrl = XtreamGroups.apiUrl(playlistUrl, itemAction) ?: return null
                read(catUrl) { r -> eachPair(r, "category_id", "category_name") { id, n -> if (id != null && n != null) g.addCategory(type, id, n) } } ?: continue
                read(itemUrl) { r -> eachPair(r, "name", "category_id") { n, id -> if (n != null && id != null) g.addItem(type, n, id) } }
            }
            android.util.Log.i("Hugo", "categorias da player_api: live=${g.size("live")} movie=${g.size("movie")} series=${g.size("series")}")
            g.takeUnless { it.isEmpty }
        } catch (e: Throwable) {
            if (e is OutOfMemoryError) System.gc()
            android.util.Log.w("Hugo", "categorias da player_api falharam: ${e.javaClass.simpleName}")
            null
        }
    }

    private suspend fun importM3uFullyLocalStreaming(
        playlistId: String,
        tmp: java.io.File,
        onProgress: (String) -> Unit,
        onFraction: (Float?) -> Unit,
        groups: XtreamGroups? = null,
    ): Int {
        dao.deleteChannels(playlistId); dao.deleteCategories(playlistId)
        if ('\u0001' !in playlistId) invalidateSeriesTwins(playlistId)
        val batch = ArrayList<ChannelEntity>(500)
        val catCount = LinkedHashMap<String, Int>()
        var total = 0
        var pendingName = "Canal"
        var pendingGroup = "Outros"
        var pendingLogo: String? = null
        var pendingTvgId: String? = null
        var pendingTvgName: String? = null
        val fileLen = tmp.length().coerceAtLeast(1L)
        var processedBytes = 0L

        val reader = tmp.bufferedReader(Charsets.UTF_8)
        try {
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                processedBytes += (line?.length?.toLong() ?: 0L) + 1L
                val t = line!!.trim()
                if (t.startsWith("#EXTM3U", ignoreCase = true)) {
                    Regex("""(?:url-tvg|x-tvg-url)\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(t)
                        ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { PlaylistRepository.rememberEpgLink(realId(playlistId), it) }
                } else if (t.startsWith("#EXTINF", ignoreCase = true)) {
                    pendingName = extractExtinfName(t)
                    pendingGroup = RX_GROUP.find(t)?.groupValues?.get(1)?.trim()?.ifBlank { "Outros" } ?: "Outros"
                    pendingLogo = RX_LOGO.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    pendingTvgId = RX_TVGID.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    pendingTvgName = RX_TVGNAME.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                } else if (t.isNotEmpty() && !t.startsWith("#")) {
                    // o tipo sai do group-title original + URL (a categoria da API, ex. "Canais ⫸ Novelas 24h", confundiria)
                    val type = classifyType(pendingName, pendingGroup, t)
                    var seriesName: String? = null
                    var season: Int? = null
                    var episode: Int? = null
                    if (type == "series") {
                        SeriesParser.parse(pendingName)?.let {
                            seriesName = it.seriesName
                            season = it.season
                            episode = it.episode
                        }
                        if (seriesName == null) seriesName = pendingName
                    }
                    if (groups != null) {
                        val apiGroup = if (type == "series") groups.groupFor(type, seriesName, pendingName)
                            else groups.groupFor(type, pendingName, pendingTvgName)
                        if (apiGroup != null) pendingGroup = apiGroup
                    }
                    batch.add(
                        ChannelEntity(
                            id = 0L, name = pendingName, url = t, logo = pendingLogo,
                            group = pendingGroup, type = type, playlistId = playlistId,
                            seriesName = seriesName, season = season, episode = episode,
                            epgId = if (type == "live") (pendingTvgId ?: pendingTvgName) else null,
                        )
                    )
                    val ck = "$type\t$pendingGroup"
                    catCount[ck] = (catCount[ck] ?: 0) + 1
                    total++
                    if (batch.size >= 500) {
                        dao.insertChannels(batch.toList())
                        batch.clear()
                        if (total % 500 == 0) {
                            val fraction = (processedBytes.toFloat() / fileLen).coerceIn(0f, 1f)
                            val pct = (85 + fraction * 14).toInt().coerceIn(85, 99)
                            onProgress("Organizando... $pct% ($total itens)")
                            onFraction(0.85f + fraction * 0.14f)
                        }
                    }
                    pendingName = "Canal"
                    pendingGroup = "Outros"
                    pendingLogo = null
                    pendingTvgId = null
                    pendingTvgName = null
                }
            }
        } finally {
            reader.close()
        }
        if (batch.isNotEmpty()) dao.insertChannels(batch)

        val categories = ArrayList<CategoryEntity>()
        // com as categorias da API: mesma ordem do modo normal (as que só existem no M3U vêm depois)
        val ordered = if (groups == null) catCount.entries.toList() else catCount.entries.withIndex()
            .sortedBy { (i, e) -> val p = e.key.split("\t", limit = 2); groups.position(p[0], p.getOrElse(1) { "" }) ?: (100_000 + i) }
            .map { it.value }
        var pos = 0
        for ((ck, count) in ordered) {
            val parts = ck.split("\t", limit = 2)
            val type = parts.getOrElse(0) { "live" }
            val name = parts.getOrElse(1) { "Outros" }
            categories.add(CategoryEntity(name = name, count = count, type = type, playlistId = playlistId, position = pos++))
            if (categories.size >= 200) {
                dao.insertCategories(categories.toList())
                categories.clear()
            }
        }
        if (categories.isNotEmpty()) dao.insertCategories(categories)
        return total
    }

    suspend fun deletePlaylist(playlistId: String) = withContext(Dispatchers.IO) {
        val key = k(playlistId)
        dao.deleteChannels(key); dao.deleteCategories(key); invalidateSeriesTwins(playlistId)
        dao.deleteChannels(playlistId); dao.deleteCategories(playlistId)
        genPrefs.edit().remove(playlistId).commit()
        cleanupOld(playlistId, emptySet())
    }

    suspend fun getChannels(playlistId: String, type: String, group: String? = null, page: Int = 0, pageSize: Int = PAGE_SIZE) =
        withContext(Dispatchers.IO) {
            if (group != null) dao.getByTypeAndGroup(k(playlistId), type, group, pageSize, page * pageSize).r()
            else dao.getByType(k(playlistId), type, pageSize, page * pageSize).r()
        }

    /** Dedup pronto sem esperar: se ainda nao calculou, dispara em segundo plano e a
     *  busca responde ja (sem segurar a tela atras do calculo de 17 mil+ linhas). */
    private fun dedupeReadyNow(playlistId: String, type: String): Boolean {
        if (!dedupeFor(type)) return false
        if (dedupReady[playlistId] == true || AppSettings.isDedupReady(playlistId)) return true
        bgScope.launch { ensureDedup(playlistId) }
        return false
    }

    suspend fun page(playlistId: String, type: String, group: String?, query: String?, page: Int, pageSize: Int = PAGE_SIZE): List<ChannelEntity> =
        withContext(Dispatchers.IO) {
            // repetidos (cópias do filme / qualidades do canal) somem e viram opção no item principal
            dao.page(k(playlistId), type, group, query?.trim()?.takeIf { it.isNotEmpty() }, type == "live", pageSize, page * pageSize, dedupeReadyNow(playlistId, type), hiddenGroups(playlistId, type, group)).r()
        }

    /** Categorias adultas escondidas de "Todos"/busca enquanto o bloqueio por PIN está ativo. */
    private val appContext = context.applicationContext
    private suspend fun hiddenGroups(playlistId: String, type: String, group: String?): List<String> {
        val none = listOf(NO_GROUP)
        if (group != null || !AdultLock.isLocked(appContext)) return none
        return none + dao.getCategories(k(playlistId), type).rc().map { it.name }.filter { AdultLock.isAdultCategory(it) }
    }

    suspend fun countFiltered(playlistId: String, type: String, group: String?, query: String?): Int =
        withContext(Dispatchers.IO) { dao.countFiltered(k(playlistId), type, group, query?.trim()?.takeIf { it.isNotEmpty() }, dedupeReadyNow(playlistId, type), hiddenGroups(playlistId, type, group)) }

    /** Filmes contando as cópias (dublado/legendado/4K/repetido) como um só. */
    suspend fun mergedMovieCount(playlistId: String): Int = countFiltered(playlistId, "movie", null, null)

    /** Canais ao vivo contando as qualidades do mesmo canal como um só (quando agrupado). */
    suspend fun mergedLiveCount(playlistId: String): Int = countFiltered(playlistId, "live", null, null)

    /** Para cada filme dublado da lista, a versão legendada exata ("Nome [L] (Ano)"), se existir. Chave = id do dublado. */
    suspend fun legendadoTwins(playlistId: String, movies: List<ChannelEntity>): Map<Long, ChannelEntity> = withContext(Dispatchers.IO) {
        val wanted = HashMap<String, Long>()
        movies.filter { it.type == "movie" && !MovieTwins.isLegendado(it.name) }.forEach { m ->
            MovieTwins.legendadoCandidates(m.name).forEach { wanted.putIfAbsent(it, m.id) }
        }
        if (wanted.isEmpty()) return@withContext emptyMap()
        val out = HashMap<Long, ChannelEntity>()
        wanted.keys.toList().chunked(400).forEach { chunk ->
            dao.byNames(k(playlistId), "movie", chunk).r().forEach { l -> wanted[l.name]?.let { out.putIfAbsent(it, l) } }
        }
        out
    }

    // pares dublada/legendada calculados 1x por playlist (refeito após sincronizar)
    private val twinsReady = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val twinsMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun ensureSeriesTwins(playlistId: String) = withContext(Dispatchers.IO) {
        if (twinsReady[playlistId] == true) return@withContext
        twinsMutex.withLock {
            if (twinsReady[playlistId] == true) return@withLock
            runCatching {
                val pairs = SeriesTwins.pairs(dao.seriesNames(k(playlistId)))
                dao.deleteSeriesTwins(k(playlistId))
                if (pairs.isNotEmpty()) pairs.entries.chunked(500).forEach { ch -> dao.insertSeriesTwins(ch.map { SeriesTwinEntity(k(playlistId), it.key, it.value) }) }
            }
            twinsReady[playlistId] = true
        }
    }

    fun invalidateSeriesTwins(playlistId: String) {
        twinsReady.remove(playlistId)
        // a lista mudou: os repetidos são recalculados (as cópias novas do provedor entram no grupo certo)
        dedupReady.remove(playlistId)
        AppSettings.setDedupReady(playlistId, false)
    }

    // repetidos (qualidades do mesmo canal / cópias do mesmo filme): calculado 1x por lista baixada e guardado no banco
    private val dedupReady = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val dedupMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun ensureDedup(playlistId: String) = withContext(Dispatchers.IO) {
        if (dedupReady[playlistId] == true) return@withContext
        dedupMutex.withLock {
            if (dedupReady[playlistId] == true) return@withLock
            if (AppSettings.isDedupReady(playlistId)) { dedupReady[playlistId] = true; return@withLock }
            runCatching {
                val rows = dao.dedupSources(k(playlistId)).map { DedupRow(it.id, it.name, it.group, it.type, it.epgId) }
                val marks = ContentDedup.compute(rows) { AdultLock.isAdultCategory(it) }
                db.runInTransaction {
                    val w = db.openHelper.writableDatabase
                    w.compileStatement("UPDATE channels SET dupOf = NULL, dupOfAll = NULL, variantTags = NULL, variantTagsAll = NULL WHERE playlistId = ?").use { st ->
                        st.bindString(1, k(playlistId)); st.executeUpdateDelete()
                    }
                    w.compileStatement("UPDATE channels SET dupOf = ?, dupOfAll = ?, variantTags = ?, variantTagsAll = ? WHERE id = ?").use { st ->
                        marks.forEach { (id, m) ->
                            st.clearBindings()
                            m.dupOf?.let { st.bindLong(1, it) } ?: st.bindNull(1)
                            m.dupOfAll?.let { st.bindLong(2, it) } ?: st.bindNull(2)
                            m.tags?.let { st.bindString(3, it) } ?: st.bindNull(3)
                            m.tagsAll?.let { st.bindString(4, it) } ?: st.bindNull(4)
                            st.bindLong(5, id)
                            st.executeUpdateDelete()
                        }
                    }
                }
                AppSettings.setDedupReady(playlistId, true)
            }.onFailure { android.util.Log.w("Hugo", "dedup falhou", it) }
            dedupReady[playlistId] = true
        }
    }

    /** Ao vivo agrupa qualidades? (Configurações > Player) */
    private fun liveGrouped() = AppSettings.groupLiveQualities
    private fun dedupeFor(type: String) = type == "movie" || (type == "live" && liveGrouped())

    /**
     * Todas as versões de um item visível (ordem da lista), no mesmo escopo da tela:
     * categoria aberta ([group] != null) usa dupOf; "Todos" usa dupOfAll.
     */
    suspend fun variantsOf(item: ChannelEntity, group: String?): List<ChannelEntity> = withContext(Dispatchers.IO) {
        ensureDedup(item.playlistId)
        val all = group == null
        runCatching { dao.variantsOf(k(item.playlistId), item.type, item.id, all).r() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(item)
    }

    /** Para favoritos/recentes: o item visível em "Todos" de cada canal (a cópia vira o principal do grupo). */
    suspend fun liveRepresentatives(list: List<ChannelEntity>): List<ChannelEntity> = withContext(Dispatchers.IO) {
        if (!liveGrouped() || list.isEmpty()) return@withContext list
        list.firstOrNull()?.let { ensureDedup(it.playlistId) }
        val fresh = list.map { it.id }.chunked(500).flatMap { dao.byIds(it).r() }.associateBy { it.id }
        val repIds = list.mapNotNull { (fresh[it.id] ?: it).dupOfAll }.distinct()
        val reps = repIds.chunked(500).flatMap { dao.byIds(it).r() }.associateBy { it.id }
        val seen = HashSet<Long>()
        list.mapNotNull { c ->
            val f = fresh[c.id] ?: c
            val r = f.dupOfAll?.let { reps[it] } ?: f
            if (seen.add(r.id)) r else null
        }
    }

    /** Versão dublada/legendada da mesma série (null = só existe uma). */
    suspend fun seriesTwinOf(playlistId: String, name: String): SeriesTwinEntity? {
        ensureSeriesTwins(playlistId)
        return withContext(Dispatchers.IO) { dao.seriesTwinOf(k(playlistId), name) }
    }

    /** dublada -> legendada para os nomes da página. */
    suspend fun seriesTwinsForDubs(playlistId: String, names: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        if (names.isEmpty()) emptyMap() else dao.seriesTwinsForDubs(k(playlistId), names.take(900)).associate { it.dubName to it.legName }
    }

    suspend fun seriesPage(playlistId: String, group: String?, query: String?, page: Int, pageSize: Int = PAGE_SIZE): List<SeriesSummary> =
        withContext(Dispatchers.IO) {
            if (twinsReady[playlistId] != true) bgScope.launch { ensureSeriesTwins(playlistId) }
            dao.seriesPage(k(playlistId), group, query?.trim()?.takeIf { it.isNotEmpty() }, pageSize, page * pageSize, hiddenGroups(playlistId, "series", group))
        }

    suspend fun seriesCount(playlistId: String, group: String?, query: String?): Int =
        withContext(Dispatchers.IO) {
            if (twinsReady[playlistId] != true) bgScope.launch { ensureSeriesTwins(playlistId) }
            dao.seriesCount(k(playlistId), group, query?.trim()?.takeIf { it.isNotEmpty() }, hiddenGroups(playlistId, "series", group))
        }

    suspend fun episodes(playlistId: String, seriesName: String): List<ChannelEntity> =
        withContext(Dispatchers.IO) { dao.episodes(k(playlistId), seriesName).r() }

    /** Canais ao vivo pelas URLs, na mesma ordem pedida (favoritos / recentes). */
    suspend fun liveByUrls(playlistId: String, urls: List<String>): List<ChannelEntity> = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyList()
        val found = HashMap<String, ChannelEntity>()
        urls.distinct().chunked(500).forEach { chunk -> dao.liveByUrls(k(playlistId), chunk).r().forEach { found.putIfAbsent(it.url, it) } }
        urls.mapNotNull { found[it] }
    }

    /** Itens (qualquer tipo) pelas URLs — favoritos. */
    suspend fun byUrls(playlistId: String, urls: List<String>): List<ChannelEntity> = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyList()
        urls.distinct().chunked(500).flatMap { dao.byUrls(k(playlistId), it).r() }
    }

    /** Janela da lista ao vivo (mesma ordem da tela), para zapear no player. */
    suspend fun liveWindow(playlistId: String, group: String?, query: String?, offset: Int, limit: Int): List<ChannelEntity> =
        withContext(Dispatchers.IO) {
            ensureDedup(playlistId)
            // mesma lista da tela: com qualidades agrupadas, zapear pula de canal (não de qualidade)
            dao.page(k(playlistId), "live", group, query?.trim()?.takeIf { it.isNotEmpty() }, true, limit, offset.coerceAtLeast(0), dedupeFor("live"), hiddenGroups(playlistId, "live", group)).r()
        }

    suspend fun liveEpgKeys(playlistId: String) =
        withContext(Dispatchers.IO) { dao.liveEpgKeys(k(playlistId)) }

    suspend fun getCategories(playlistId: String, type: String) =
        withContext(Dispatchers.IO) { dao.getCategories(k(playlistId), type).rc() }

    /** Categorias com a contagem já juntando os repetidos (filmes sempre; ao vivo quando agrupado). */
    suspend fun getCategoriesMerged(playlistId: String, type: String): List<com.hugo.player.data.db.CategoryEntity> = withContext(Dispatchers.IO) {
        val cats = dao.getCategories(k(playlistId), type).rc()
        if (!dedupeFor(type)) return@withContext cats
        ensureDedup(playlistId)
        val counts = runCatching { dao.mergedGroupCounts(k(playlistId), type).associate { it.name to it.count } }.getOrNull() ?: return@withContext cats
        cats.map { c -> counts[c.name]?.let { c.copy(count = it) } ?: c }
    }

    suspend fun count(playlistId: String, type: String) =
        withContext(Dispatchers.IO) { dao.countByType(k(playlistId), type) }
}
