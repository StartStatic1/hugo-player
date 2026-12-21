package com.hugo.player.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Guarda o último fechamento inesperado num arquivo local (Configurações > Diagnóstico e aviso na
 * próxima abertura). Cobre:
 *  - exceção Java/Kotlin em qualquer thread (inclusive OutOfMemoryError, gravado sem alocar muito);
 *  - fechamento "sem erro Java" com o app na tela (falha nativa, decodificador, sistema matando por memória):
 *    detectado na abertura seguinte por uma marca que só é limpa ao sair da tela normalmente.
 * O "último passo" (breadcrumb) ajuda a saber onde estava (ex.: TV ao vivo, prévia).
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private const val PREFS = "hugo_crash"
    private const val KEY_PENDING_ID = "pending_id"
    private const val KEY_PENDING_REPORT = "pending_report"
    private const val KEY_SENT_ID = "sent_id"
    private const val MAX_CHARS = 12_000
    private val uploadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val urlRegex = Regex("""(?:https?|rtmps?|rtsp)://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val credRegex = Regex("""\b(username|user|password|pass|token|key|secret)=[^&\s"'<>]+""", RegexOption.IGNORE_CASE)

    /** Remove qualquer URL ou credencial antes de enviar relatório ao servidor. */
    internal fun sanitizeForUpload(text: String?, maxLen: Int): String {
        if (text.isNullOrBlank()) return ""
        val clean = credRegex.replace(urlRegex.replace(text, "[url-removida]"), "$1=[removido]").trim()
        return if (clean.length > maxLen) clean.take(maxLen) + "…" else clean
    }

    internal fun isoUtc(ms: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ms))
    }

    internal fun buildReportJson(
        appVersion: String,
        versionCode: Int,
        androidVersion: String,
        deviceManufacturer: String,
        deviceModel: String,
        lastStep: String,
        reason: String,
        exitDetail: String?,
        summary: String,
        occurredAtMs: Long,
        thread: String,
    ): String {
        val o = JSONObject()
        o.put("appVersion", sanitizeForUpload(appVersion, 40).ifEmpty { "?" })
        if (versionCode > 0) o.put("versionCode", versionCode)
        o.put("androidVersion", sanitizeForUpload(androidVersion, 40).ifEmpty { "?" })
        sanitizeForUpload(deviceManufacturer, 80).takeIf { it.isNotEmpty() }?.let { o.put("deviceManufacturer", it) }
        o.put("deviceModel", sanitizeForUpload(deviceModel, 100).ifEmpty { "Desconhecido" })
        o.put("lastStep", sanitizeForUpload(lastStep, 160).ifEmpty { "-" })
        o.put("reason", sanitizeForUpload(reason, 300).ifEmpty { "Erro desconhecido" })
        sanitizeForUpload(exitDetail, 300).takeIf { it.isNotEmpty() }?.let { o.put("exitDetail", it) }
        o.put("summary", sanitizeForUpload(summary, 2500))
        o.put("occurredAt", isoUtc(occurredAtMs))
        sanitizeForUpload(thread, 80).takeIf { it.isNotEmpty() }?.let { o.put("thread", it) }
        return o.toString()
    }
    @Volatile private var installed = false
    @Volatile private var lastStep: String = "-"
    @Volatile private var prefs: SharedPreferences? = null
    // reservado para conseguir gravar mesmo em falta de memória
    private var reserve: ByteArray? = ByteArray(256 * 1024)

    /**
     * O que fazer com uma sessão anterior que terminou com a tela aberta (sem exceção Java):
     *  - null = não é falha (o app foi ATUALIZADO, ou o usuário fechou/forçou parar) → não avisa;
     *  - texto = motivo para mostrar no aviso.
     * [prevVersionCode] = versão que estava aberta; [exitReason] = ApplicationExitInfo.reason (Android 11+), ou null.
     */
    internal fun unexpectedExitReason(prevVersionCode: Int, currentVersionCode: Int, exitReason: Int?): String? {
        // instalou uma versão nova por cima: o Android fecha a versão antiga — é esperado
        if (prevVersionCode != 0 && prevVersionCode != currentVersionCode) return null
        return when (exitReason) {
            null, REASON_UNKNOWN -> "O app fechou com a tela aberta sem erro Java (falha nativa/decodificador ou o sistema encerrou por falta de memória)."
            // não são falhas: atualização, app desativado/reativado, usuário fechou/forçou parar, permissão trocada
            REASON_PACKAGE_UPDATED, REASON_PACKAGE_STATE_CHANGE, REASON_USER_REQUESTED, REASON_USER_STOPPED,
            REASON_EXIT_SELF, REASON_PERMISSION_CHANGE -> null
            REASON_LOW_MEMORY -> "O Android fechou o app por falta de memória no aparelho."
            REASON_CRASH -> "O app fechou por um erro."
            REASON_CRASH_NATIVE -> "O app fechou por uma falha nativa (decodificador de vídeo/sistema)."
            REASON_ANR -> "O app travou e o Android o fechou (não respondia)."
            REASON_SIGNALED -> "O sistema encerrou o app (provavelmente para liberar memória)."
            REASON_EXCESSIVE_RESOURCE_USAGE -> "O Android fechou o app por uso excessivo de recursos."
            REASON_INITIALIZATION_FAILURE -> "O app não conseguiu iniciar."
            REASON_DEPENDENCY_DIED -> "Um componente do sistema usado pelo app parou."
            REASON_FREEZER -> "O Android congelou o app em segundo plano."
            REASON_OTHER -> "O sistema encerrou o app (motivo não informado pelo Android)."
            else -> "O app fechou com a tela aberta sem erro Java (código do sistema $exitReason)."
        }
    }

    // valores de android.app.ApplicationExitInfo.REASON_* (conferidos no teste contra o SDK)
    internal const val REASON_UNKNOWN = 0
    internal const val REASON_EXIT_SELF = 1
    internal const val REASON_SIGNALED = 2
    internal const val REASON_LOW_MEMORY = 3
    internal const val REASON_CRASH = 4
    internal const val REASON_CRASH_NATIVE = 5
    internal const val REASON_ANR = 6
    internal const val REASON_INITIALIZATION_FAILURE = 7
    internal const val REASON_PERMISSION_CHANGE = 8
    internal const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
    internal const val REASON_USER_REQUESTED = 10
    internal const val REASON_USER_STOPPED = 11
    internal const val REASON_DEPENDENCY_DIED = 12
    internal const val REASON_OTHER = 13
    internal const val REASON_FREEZER = 14
    internal const val REASON_PACKAGE_STATE_CHANGE = 15
    internal const val REASON_PACKAGE_UPDATED = 16

    /** Aviso antigo que na verdade foi atualização (0.5.43 mostrava "código do sistema 15/16"). */
    internal fun isStaleUpdateNotice(text: String?): Boolean =
        text != null && Regex("""código do sistema 1[56]\)""").containsMatchIn(text)

    internal const val MAX_EXIT_DESC_CHARS = 200

    internal fun formatExitDetail(
        reason: Int,
        status: Int,
        rssKb: Long,
        pssKb: Long,
        description: String?,
    ): String {
        val cleanDesc = description
            ?.replace(Regex("[\r\n]+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { if (it.length > MAX_EXIT_DESC_CHARS) it.take(MAX_EXIT_DESC_CHARS) + "…" else it }
        return "exitReason=$reason status=$status rss=${rssKb / 1024}MB pss=${pssKb / 1024}MB" +
            (cleanDesc?.let { " descricao=$it" } ?: "")
    }

    /** Motivo real da última saída do processo (Android 11+). */
    private data class ExitInfo(val reason: Int?, val detail: String)
    private fun lastExitInfo(context: Context, since: Long): ExitInfo {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ExitInfo(null, "Android sem ApplicationExitInfo")
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val e = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .firstOrNull { it.timestamp >= since - 5_000 }
            if (e == null) ExitInfo(null, "sem registro de saída do Android")
            else ExitInfo(e.reason, formatExitDetail(e.reason, e.status, e.rss, e.pss, e.description))
        }.getOrElse { ExitInfo(null, "falha ao ler saída do Android") }
    }
    fun previewDisabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("previewDisabled", false)

    fun install(context: Context, versionName: String) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val dir = app.filesDir
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val currentCode = runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0).let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else it.versionCode }
        }.getOrDefault(0)
        // aviso pendente que era só a atualização (bug da 0.5.43): apaga
        runCatching {
            val f = File(dir, FILE)
            if (f.exists() && isStaleUpdateNotice(f.readText())) { f.delete(); prefs!!.edit().putBoolean("seen", true).commit() }
        }
        // a sessão anterior ficou "na tela" e não há registro novo -> fechou sem exceção Java
        runCatching {
            val p = prefs!!
            if (p.getBoolean("foreground", false)) {
                val step = p.getString("step", "-") ?: "-"
                val at = p.getLong("foregroundAt", 0L)
                val file = File(dir, FILE)
                val exit = lastExitInfo(app, at)
                val reason = unexpectedExitReason(p.getInt("versionCode", 0), currentCode, exit.reason)
                if (reason != null && step.startsWith("TV ao vivo") && exit.reason in listOf(null, REASON_UNKNOWN, REASON_CRASH_NATIVE, REASON_LOW_MEMORY, REASON_SIGNALED)) {
                    p.edit().putBoolean("previewDisabled", true).commit()
                }
                if (reason != null && (!file.exists() || file.lastModified() < at)) {
                    val nowMs = System.currentTimeMillis()
                    val fullText = header(versionName, "-", nowMs) + "$reason\n" + "Detalhe do sistema: ${exit.detail}\n" + "Último passo: $step\n"
                    file.writeText(fullText)
                    val reportId = "$at-${exit.reason ?: "none"}"
                    val payload = buildReportJson(
                        appVersion = versionName,
                        versionCode = currentCode,
                        androidVersion = Build.VERSION.RELEASE ?: "?",
                        deviceManufacturer = Build.MANUFACTURER ?: "",
                        deviceModel = Build.MODEL ?: "Desconhecido",
                        lastStep = step,
                        reason = reason,
                        exitDetail = exit.detail,
                        summary = fullText,
                        occurredAtMs = nowMs,
                        thread = "-",
                    )
                    p.edit()
                        .putBoolean("seen", false)
                        .putString(KEY_PENDING_ID, reportId)
                        .putString(KEY_PENDING_REPORT, payload)
                        .commit()
                }
                p.edit().putBoolean("foreground", false).commit()
            }
            // o "último passo" é desta sessão (antes ficava o da sessão anterior, ex.: "prévia tocando")
            p.edit().putInt("versionCode", currentCode).putString("step", "abrindo o app").commit()
            lastStep = "abrindo o app"
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                if (error is OutOfMemoryError) reserve = null // libera memória para conseguir gravar
                val text = if (error is OutOfMemoryError) {
                    "Hugo Player $versionName · OutOfMemoryError (falta de memória)\nthread ${thread.name}\nÚltimo passo: $lastStep\n\n" +
                        error.stackTrace.take(25).joinToString("\n") { "  at $it" }
                } else {
                    format(error, thread.name, versionName) + "\nÚltimo passo: $lastStep\n"
                }
                FileOutputStream(File(dir, FILE)).use { it.write(text.take(MAX_CHARS).toByteArray()) }
                val nowMs = System.currentTimeMillis()
                val reportId = "$nowMs-${error.javaClass.simpleName}"
                val reason = if (error is OutOfMemoryError) {
                    "OutOfMemoryError (falta de memória)"
                } else {
                    "${error.javaClass.simpleName}: ${error.message ?: "sem mensagem"}"
                }
                val payload = buildReportJson(
                    appVersion = versionName,
                    versionCode = currentCode,
                    androidVersion = Build.VERSION.RELEASE ?: "?",
                    deviceManufacturer = Build.MANUFACTURER ?: "",
                    deviceModel = Build.MODEL ?: "Desconhecido",
                    lastStep = lastStep,
                    reason = reason,
                    exitDetail = null,
                    summary = text.take(2500),
                    occurredAtMs = nowMs,
                    thread = thread.name,
                )
                prefs?.edit()
                    ?.putBoolean("seen", false)
                    ?.putBoolean("foreground", false)
                    ?.putString(KEY_PENDING_ID, reportId)
                    ?.putString(KEY_PENDING_REPORT, payload)
                    ?.commit()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Marca onde o usuário está (barato: só memória + apply). */
    fun step(text: String) {
        lastStep = text
        runCatching { prefs?.edit()?.putString("step", text)?.commit() }
    }

    /** Chamar em onResume (true) / onPause (false). */
    fun setForeground(on: Boolean) {
        runCatching {
            prefs?.edit()?.putBoolean("foreground", on)?.apply { if (on) putLong("foregroundAt", System.currentTimeMillis()) }?.commit()
        }
    }

    private fun header(versionName: String, threadName: String, now: Long) =
        "Hugo Player $versionName · Android ${Build.VERSION.RELEASE ?: "?"} · ${Build.MANUFACTURER ?: "?"} ${Build.MODEL ?: "?"}\n" +
            SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(Date(now)) + " · thread $threadName\n\n"

    fun format(error: Throwable, threadName: String, versionName: String, now: Long = System.currentTimeMillis()): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        return (header(versionName, threadName, now) + sw.toString()).take(MAX_CHARS)
    }

    fun read(context: Context): String? =
        runCatching { File(context.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Registro novo ainda não mostrado no aviso de abertura. */
    fun unseen(context: Context): String? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (p.getBoolean("seen", true)) null else read(context)
    }

    fun markSeen(context: Context) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("seen", true).apply() }
    }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
        markSeen(context)
    }

    /**
     * Envia em segundo plano (silencioso, melhor esforço) o último relatório pendente
     * para o painel administrativo. Nunca reenvia o mesmo relatório e nunca incomoda o usuário.
     */
    fun uploadPendingAsync(context: Context) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pendingId = p.getString(KEY_PENDING_ID, null)?.takeIf { it.isNotBlank() } ?: return
        if (pendingId == p.getString(KEY_SENT_ID, null)) return
        val payload = p.getString(KEY_PENDING_REPORT, null)?.takeIf { it.isNotBlank() } ?: return
        uploadScope.launch {
            runCatching {
                val id = DeviceIdentity.get(app)
                if (id.deviceId.isBlank() || id.deviceKey.isBlank()) return@runCatching
                HugoApi.post("/devices/crashes", payload, id.deviceId, id.deviceKey, readTimeoutMs = 8_000)
                p.edit()
                    .putString(KEY_SENT_ID, pendingId)
                    .remove(KEY_PENDING_REPORT)
                    .apply()
            }
        }
    }
}
