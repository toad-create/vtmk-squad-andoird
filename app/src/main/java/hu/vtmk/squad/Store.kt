package hu.vtmk.squad

import android.content.Context

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("squad", Context.MODE_PRIVATE)
    var server: String
        get() = p.getString("server", "") ?: ""
        set(v) { p.edit().putString("server", v).apply() }
    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) { p.edit().putString("token", v).apply() }
    var login: String
        get() = p.getString("login", "") ?: ""
        set(v) { p.edit().putString("login", v).apply() }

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
