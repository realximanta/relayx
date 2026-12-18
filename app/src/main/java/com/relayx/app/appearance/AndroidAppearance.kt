package com.relayx.app.appearance

import android.content.Context

/** Process-wide so multiple Android windows observe the same local preference changes. */
internal object AndroidAppearance {
    @Volatile private var cached: AppearanceStore? = null

    fun store(context: Context): AppearanceStore = cached ?: synchronized(this) {
        cached ?: AppearanceStore(PrivateAppearancePrefs(context.applicationContext)).also { cached = it }
    }
}

private class PrivateAppearancePrefs(context: Context) : AppearancePersistence {
    private val prefs = context.getSharedPreferences("relayx.appearance.v1", Context.MODE_PRIVATE)
    override fun read(): Map<String, *> = prefs.all
    override fun write(values: Map<String, String>) {
        prefs.edit().apply { values.forEach { (key, value) -> putString(key, value) } }.apply()
    }
}
