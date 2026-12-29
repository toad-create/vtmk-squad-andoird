package hu.vtmk.squad

import android.content.Context
import android.provider.Settings
import java.util.Locale

internal object SquadDevice {
    private val hex = Regex("[0-9a-fA-F]{1,16}")

    fun identifier(context: Context): String {
        val raw = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: SecurityException) {
            null
        }
        if (raw == null || !hex.matches(raw)) {
            throw ApiException(0, "device_unavailable", "Device identifier is unavailable.")
        }
        return "android:" + raw.lowercase(Locale.ROOT).padStart(16, '0')
    }
}
