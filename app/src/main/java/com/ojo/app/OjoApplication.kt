package com.ojo.app

import android.app.Application
import com.ojo.app.data.preferences.ThemePreferencesRepository

class OjoApplication : Application() {
    lateinit var themePreferences: ThemePreferencesRepository
        private set

    override fun onCreate() {
        super.onCreate()
        themePreferences = ThemePreferencesRepository(this)
    }
}
