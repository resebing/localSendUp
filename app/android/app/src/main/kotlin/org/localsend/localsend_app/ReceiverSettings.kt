package org.localsend.localsend_app

import android.content.Context

/// Switches for background receiving. They live in native preferences so the
/// service, the boot receiver, and the Quick Settings tile can read them
/// without starting Dart.
object ReceiverSettings {
    const val BACKGROUND = "background"
    const val BOOT = "boot"
    const val KEEP_AWAKE = "keepAwake"
    const val NOTIFY_RECEIVED = "notifyReceived"
    const val REQUEST_ACTIONS = "requestActions"
    const val FAVORITES_FIRST = "favoritesFirst"

    private val defaults = mapOf(
        BACKGROUND to true,
        BOOT to true,
        KEEP_AWAKE to false,
        NOTIFY_RECEIVED to true,
        REQUEST_ACTIONS to false,
        FAVORITES_FIRST to false,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("localsend_receiver", Context.MODE_PRIVATE)

    fun isKnown(key: String) = defaults.containsKey(key)

    fun get(context: Context, key: String): Boolean =
        prefs(context).getBoolean(key, defaults.getValue(key))

    fun set(context: Context, key: String, value: Boolean) {
        if (!isKnown(key)) {
            return
        }
        prefs(context).edit().putBoolean(key, value).apply()
    }

    fun all(context: Context): Map<String, Boolean> = defaults.keys.associateWith { get(context, it) }
}
