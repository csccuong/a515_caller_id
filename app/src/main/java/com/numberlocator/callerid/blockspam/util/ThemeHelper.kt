package com.numberlocator.callerid.blockspam.util

import androidx.appcompat.app.AppCompatDelegate
import com.numberlocator.callerid.blockspam.domain.model.ThemeMode

object ThemeHelper {
    fun applyTheme(mode: ThemeMode) {
        val target = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }
}
