package com.numberlocator.callerid.blockspam.util

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.cscmobi.libraryads.commons.sharepreference.CSCSPFHolder
import java.util.Locale

object LocaleHelper {

    private const val PREFS_NAME = "caller_id_locale_prefs"
    private const val KEY_LANGUAGE = "selected_language_code"

    /**
     * Reads only the app-persisted language code (not overwritten prematurely by
     * CSCLanguageActivity before LanguageSetting.onDone fires).
     */
    fun getAppSavedLanguage(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, "")
            .orEmpty()
    }

    fun getSavedLanguage(context: Context): String {
        val cscLang = runCatching { CSCSPFHolder.get().language_code_selected }.getOrNull()
        if (!cscLang.isNullOrBlank()) {
            return cscLang
        }
        return getAppSavedLanguage(context)
    }

    fun saveLanguage(context: Context, languageCode: String) {
        if (languageCode.isNotEmpty()) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANGUAGE, languageCode)
                .commit()
            runCatching { CSCSPFHolder.get().language_code_selected = languageCode }
        }
    }

    fun syncAndApplyLocale(context: Context) {
        val cscLang = runCatching { CSCSPFHolder.get().language_code_selected }.getOrNull().orEmpty()
        val appLang = getAppSavedLanguage(context)
        when {
            cscLang.isNotBlank() && !cscLang.equals(appLang, ignoreCase = true) -> {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LANGUAGE, cscLang)
                    .commit()
            }
            cscLang.isBlank() && appLang.isNotBlank() -> {
                runCatching { CSCSPFHolder.get().language_code_selected = appLang }
            }
        }
        val activeLang = getSavedLanguage(context)
        if (activeLang.isNotBlank()) {
            applyAppCompatLocales(activeLang)
            applySavedLocale(context)
        }
    }

    fun resolveLocale(languageCode: String): Locale {
        if (languageCode.isBlank()) return Locale.getDefault()
        return when {
            languageCode.equals("in", ignoreCase = true) || languageCode.equals("id", ignoreCase = true) ->
                @Suppress("DEPRECATION") Locale("in")
            languageCode.equals("tl", ignoreCase = true) || languageCode.equals("fil", ignoreCase = true) ->
                @Suppress("DEPRECATION") Locale("tl")
            else -> Locale.forLanguageTag(languageCode)
        }
    }

    fun toBcp47Tag(languageCode: String): String {
        return when {
            languageCode.equals("in", ignoreCase = true) || languageCode.equals("id", ignoreCase = true) -> "id"
            languageCode.equals("tl", ignoreCase = true) || languageCode.equals("fil", ignoreCase = true) -> "tl"
            else -> languageCode
        }
    }

    fun applyAppCompatLocales(languageCode: String) {
        if (languageCode.isBlank()) return
        val desired = LocaleListCompat.forLanguageTags(toBcp47Tag(languageCode))
        val current = AppCompatDelegate.getApplicationLocales()
        if (current != desired) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }

    fun wrapContext(base: Context): Context {
        val language = getSavedLanguage(base)
        if (language.isBlank()) return base
        val locale = resolveLocale(language)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLocales(LocaleList(locale))
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(config)
    }

    fun applySavedLocale(context: Context) {
        val language = getSavedLanguage(context)
        if (language.isBlank()) return
        val locale = resolveLocale(language)
        updateContextHierarchyResources(context, locale)
    }

    fun changeLanguage(context: Context, languageCode: String) {
        if (languageCode.isBlank()) return
        saveLanguage(context, languageCode)
        val locale = resolveLocale(languageCode)
        updateContextHierarchyResources(context, locale)
        val appCtx = context.applicationContext
        if (appCtx != null && appCtx !== context) {
            updateContextHierarchyResources(appCtx, locale)
        }
        applyAppCompatLocales(languageCode)
    }

    @Suppress("DEPRECATION")
    private fun updateContextHierarchyResources(context: Context, locale: Locale) {
        Locale.setDefault(locale)
        LocaleList.setDefault(LocaleList(locale))
        var cursor: Context? = context
        val visited = HashSet<Int>(4)
        while (cursor != null && visited.add(System.identityHashCode(cursor))) {
            val res = cursor.resources
            if (res != null) {
                val config = Configuration(res.configuration).apply {
                    setLocale(locale)
                    setLocales(LocaleList(locale))
                    setLayoutDirection(locale)
                }
                res.updateConfiguration(config, res.displayMetrics)
            }
            cursor = (cursor as? ContextWrapper)?.baseContext
        }
    }
}
