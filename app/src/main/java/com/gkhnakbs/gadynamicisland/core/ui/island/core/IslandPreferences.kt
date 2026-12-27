package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.content.Context

/**
 * Lightweight persistent user preferences for the Dynamic Island overlay.
 */
object IslandPreferences {
    private const val PREFS_NAME = "prefs_island_settings"
    private const val KEY_SHOW_IDLE_PILL = "show_idle_pill"
    private const val KEY_LONG_PRESS_HINT_SHOWN = "long_press_expand_hint_shown"

    fun isIdlePillEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_IDLE_PILL, true)
    }

    fun setIdlePillEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOW_IDLE_PILL, enabled)
            .apply()
    }

    fun hasSeenLongPressExpandHint(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LONG_PRESS_HINT_SHOWN, false)
    }

    fun setLongPressExpandHintShown(context: Context, shown: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LONG_PRESS_HINT_SHOWN, shown)
            .apply()
    }
}
