package com.hugo.player.data

/**
 * Confere o APK baixado antes de abrir o instalador. Campos do update.json são opcionais
 * (releases antigas não têm sha256): o que não veio não é conferido. O pacote do APK sempre
 * precisa ser o deste app.
 * @return null = ok; senão a mensagem para o usuário.
 */
object UpdateVerify {
    data class Expected(val sha256: String?, val packageName: String?, val versionCode: Int?)

    fun check(expected: Expected, actualSha256: String, apkPackage: String?, apkVersionCode: Long?, myPackage: String): String? {
        val sha = expected.sha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (sha != null && sha != actualSha256.lowercase()) return "A atualização baixada não confere (arquivo diferente do publicado). Tente de novo."
        if (apkPackage == null) return "O arquivo baixado não é um APK válido. Tente de novo."
        if (apkPackage != myPackage) return "A atualização baixada é de outro app. Instalação recusada."
        val pkg = expected.packageName?.trim()?.takeIf { it.isNotEmpty() }
        if (pkg != null && pkg != myPackage) return "A atualização publicada é de outro app. Instalação recusada."
        val code = expected.versionCode?.takeIf { it > 0 }
        if (code != null && apkVersionCode != null && apkVersionCode != code.toLong()) return "A versão baixada não é a publicada. Tente de novo."
        return null
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
