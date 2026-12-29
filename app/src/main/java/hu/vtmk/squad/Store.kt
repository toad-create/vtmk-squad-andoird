package hu.vtmk.squad

import android.content.Context

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("squad", Context.MODE_PRIVATE)
    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) { p.edit().putString("token", v).apply() }
    val login: String
        get() = p.getString("login", "") ?: ""

    fun restoreSession(serverAddress: String): String {
        if (p.getString("server", null) == serverAddress) return token
        // A másik szerveren mentett munkamenet és szobaazonosító nem használható itt.
        p.edit().remove("server").remove("token").remove("login").remove("lastVoice").apply()
        return ""
    }

    fun saveSession(serverAddress: String, token: String, login: String) {
        p.edit().putString("server", serverAddress).putString("token", token).putString("login", login).apply()
    }

    var autoJoin: Boolean
        get() = p.getBoolean("autoJoin", true)
        set(v) { p.edit().putBoolean("autoJoin", v).apply() }
    var noise: Boolean
        get() = p.getBoolean("noise", true)
        set(v) { p.edit().putBoolean("noise", v).apply() }
    var echo: Boolean
        get() = p.getBoolean("echo", true)
        set(v) { p.edit().putBoolean("echo", v).apply() }
    var agc: Boolean
        get() = p.getBoolean("agc", true)
        set(v) { p.edit().putBoolean("agc", v).apply() }
    var lastVoice: Long
        get() = p.getLong("lastVoice", 0L)
        set(v) { p.edit().putLong("lastVoice", v).apply() }
}
