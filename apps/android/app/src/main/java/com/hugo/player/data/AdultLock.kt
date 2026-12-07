package com.hugo.player.data

import android.content.Context
import java.security.MessageDigest

/**
 * Bloqueio por PIN das categorias adultas (ao vivo, filmes e séries).
 * A categoria é detectada pelo nome; o PIN é pedido uma vez por sessão (até fechar o app).
 */
object AdultLock {
    private const val PREFS = "hugo_lock"
    private val adultRegex = Regex("((?<!\\p{L})adult[oa]?s?(?!\\p{L})|xxx|\\+\\s?18(?!\\d)|(?<!\\d)18\\s?\\+|(?<!\\p{L})porn)", RegexOption.IGNORE_CASE)

    @Volatile var unlockedThisSession = false
        private set

    fun isAdultCategory(name: String?): Boolean = name != null && adultRegex.containsMatchIn(name)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("enabled", false) && hasPin(ctx)
    fun hasPin(ctx: Context): Boolean = !prefs(ctx).getString("pin", null).isNullOrBlank()

    /** Bloqueado agora (ligado e ainda não desbloqueado nesta sessão). */
    fun isLocked(ctx: Context): Boolean = isEnabled(ctx) && !unlockedThisSession

    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("enabled", on).apply(); if (on) unlockedThisSession = false }

    fun setPin(ctx: Context, pin: String) {
        prefs(ctx).edit().putString("pin", hash(ctx, pin)).apply()
        unlockedThisSession = false
    }

    const val MAX_FAILS = 5
    const val LOCK_MS = 60_000L

    /** Segundos que faltam da trava por erros seguidos (0 = livre). Guardado nas prefs: fechar o app não zera. */
    fun lockedSeconds(ctx: Context, now: Long = System.currentTimeMillis()): Int {
        val until = prefs(ctx).getLong("lockUntil", 0L).coerceAtMost(now + LOCK_MS) // relógio voltou: não trava pra sempre
        return if (until > now) ((until - now + 999) / 1000).toInt() else 0
    }

    /** Novo (erros, travadoAté) depois de uma tentativa. 5 erros seguidos → 60 s de trava; acerto zera. */
    fun step(fails: Int, now: Long, ok: Boolean): Pair<Int, Long> = when {
        ok -> 0 to 0L
        fails + 1 >= MAX_FAILS -> 0 to now + LOCK_MS
        else -> (fails + 1) to 0L
    }

    fun check(ctx: Context, pin: String): Boolean {
        val now = System.currentTimeMillis()
        if (lockedSeconds(ctx, now) > 0) return false
        val ok = prefs(ctx).getString("pin", null) == hash(ctx, pin)
        val (fails, until) = step(prefs(ctx).getInt("fails", 0), now, ok)
        prefs(ctx).edit().putInt("fails", fails).putLong("lockUntil", until).apply()
        return ok
    }

    /** Mensagem depois de um PIN recusado. */
    fun pinError(ctx: Context): String {
        val s = lockedSeconds(ctx)
        if (s > 0) return "Muitas tentativas. Aguarde ${s}s."
        val left = MAX_FAILS - prefs(ctx).getInt("fails", 0)
        return if (left in 1..2) "PIN errado ($left tentativa${if (left > 1) "s" else ""} antes de travar 1 min)" else "PIN errado"
    }

    /** Confere e, se certo, libera até fechar o app. */
    fun unlock(ctx: Context, pin: String): Boolean = check(ctx, pin).also { if (it) unlockedThisSession = true }

    fun validPinFormat(pin: String): Boolean = pin.length in 4..6 && pin.all { it.isDigit() }

    private fun hash(ctx: Context, pin: String): String {
        val salt = prefs(ctx).getString("salt", null) ?: java.util.UUID.randomUUID().toString().also { prefs(ctx).edit().putString("salt", it).apply() }
        return MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
