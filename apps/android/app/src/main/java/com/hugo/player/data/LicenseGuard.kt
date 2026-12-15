package com.hugo.player.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Trava de licença (um lugar só): decide se o app abre ou mostra a tela de planos.
 * Generosa com a rede: só bloqueia quando o SERVIDOR respondeu que a licença não está ativa
 * (agora ou na última resposta guardada). Sem internet / erro do servidor / 401 → usa a última
 * resposta conhecida; sem nenhuma → deixa entrar.
 */
object LicenseGuard {
    data class Snapshot(
        val active: Boolean,
        val type: String,
        val plan: String,
        val expiresAt: String?,
        val trialDenied: Boolean,
        val pending: String?,
        val checkedAt: Long,
    ) {
        fun toJson(): String = JSONObject()
            .put("active", active).put("type", type).put("plan", plan)
            .put("expiresAt", expiresAt ?: JSONObject.NULL).put("trialDenied", trialDenied)
            .put("pending", pending ?: JSONObject.NULL).put("checkedAt", checkedAt).toString()

        companion object {
            fun fromJson(s: String?): Snapshot? = runCatching {
                val o = JSONObject(s ?: return null)
                Snapshot(
                    o.getBoolean("active"), o.optString("type"), o.optString("plan"),
                    o.optString("expiresAt").takeIf { it.isNotBlank() && it != "null" },
                    o.optBoolean("trialDenied"), o.optString("pending").takeIf { it.isNotBlank() && it != "null" },
                    o.optLong("checkedAt"),
                )
            }.getOrNull()

            /** Resposta do GET /devices/status. */
            fun fromStatus(json: String, now: Long): Snapshot {
                val l = JSONObject(json).getJSONObject("license")
                return Snapshot(
                    active = l.optBoolean("active", false),
                    type = l.optString("type", "trial"),
                    plan = l.optString("plan", "trial"),
                    expiresAt = l.optString("expiresAt").takeIf { it.isNotBlank() && it != "null" },
                    trialDenied = l.optBoolean("trialDenied", false),
                    pending = l.optString("trialPending").takeIf { it.isNotBlank() && it != "null" },
                    checkedAt = now,
                )
            }
        }
    }

    sealed interface Check {
        data class Ok(val snapshot: Snapshot) : Check
        /** sem internet, timeout, 5xx, 401/404… — qualquer coisa que não é uma resposta de licença */
        data object Unknown : Check
    }

    /** null = deixa entrar; senão, a licença inativa que justifica a tela de planos. */
    fun decide(check: Check, last: Snapshot?): Snapshot? = when (check) {
        is Check.Ok -> check.snapshot.takeIf { !it.active }
        Check.Unknown -> last?.takeIf { !it.active }
    }

    /**
     * Botão "Entrar com teste grátis" na tela de ativação.
     * A resposta do servidor manda: teste ativo (inclusive liberado pelo admin)
     * mostra o botão mesmo se ficou uma marca antiga de "já usou" no aparelho;
     * licença inativa nunca mostra. Sem resposta ainda, vale a marca local e
     * a tela bloqueada (teste vencido/recusado) não oferece teste de novo.
     */
    fun trialButtonVisible(snapshot: Snapshot?, localTrialDenied: Boolean, blocked: Boolean): Boolean =
        if (snapshot != null) snapshot.active && snapshot.plan == "trial"
        else !blocked && !localTrialDenied

    /** Aviso "já usou o teste" — só quando o teste está mesmo recusado/inativo. */
    fun trialDeniedNoticeVisible(snapshot: Snapshot?, localTrialDenied: Boolean): Boolean =
        if (snapshot != null) !snapshot.active && snapshot.trialDenied else localTrialDenied

    /** Aviso do "Já paguei · verificar" (null = plano pago ativo, entra direto). */
    fun manualCheckNotice(snapshot: Snapshot): String? = when {
        snapshot.active && snapshot.plan != "trial" -> null
        snapshot.active -> "Teste grátis ativo: toque em Entrar com teste grátis."
        snapshot.trialDenied -> "Teste grátis já usado neste aparelho. Para continuar, ative um plano."
        snapshot.pending != null -> "Teste grátis aguardando liberação. Fale com o suporte ou ative um plano."
        else -> "Pagamento ainda não confirmado. Se já pagou, aguarde um instante e verifique de novo."
    }

    private const val PREFS = "hugo_license"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun last(c: Context): Snapshot? = Snapshot.fromJson(prefs(c).getString("last", null))
    fun save(c: Context, s: Snapshot) {
        prefs(c).edit().putString("last", s.toJson()).apply()
        // a marca local acompanha o servidor: teste/plano ativo apaga o "já usou" antigo
        DeviceIdentity.setTrialDenied(c, !s.active && s.trialDenied)
    }

    private val _recheck = MutableStateFlow(0)
    val recheck: StateFlow<Int> = _recheck
    fun requestRecheck() { _recheck.value = _recheck.value + 1 }

    /** Consulta o servidor e devolve a decisão (já salvando a resposta). */
    suspend fun check(c: Context): Snapshot? {
        val idt = DeviceIdentity.get(c)
        val result: Check = try {
            val body = HugoApi.get("/devices/status", idt.deviceId, idt.deviceKey, readTimeoutMs = 20_000)
            Check.Ok(Snapshot.fromStatus(body, System.currentTimeMillis()).also { save(c, it) })
        } catch (e: Exception) {
            Check.Unknown
        }
        return decide(result, last(c))
    }
}
