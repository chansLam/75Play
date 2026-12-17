package com.shihab.diplay

import android.content.Context
import android.view.View
import com.shihab.diplay.host.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class AppLocaleTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun pickerPersistsAllLanguagesOnNewerHostsToo() {
        for (language in AppLocale.ALL) {
            AppLocale.save(context, language)
            assertEquals(language, AppLocale.preference(context))
        }
    }

    @Test fun invalidStoredLanguageFallsBackToSystem() {
        context.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit()
            .putString("app_language", "invalid").commit()
        assertEquals(AppLocale.SYSTEM, AppLocale.preference(context))
        assertSame(context, AppLocale.wrap(context))
    }

    @Test fun persistedChinesePreferenceWinsUntilExplicitReset() {
        AppLocale.save(context, AppLocale.TRADITIONAL_CHINESE)
        repeat(2) {
            assertEquals(Locale.TRADITIONAL_CHINESE, AppLocale.wrap(context).resources.configuration.locale)
        }
        AppLocale.save(context, AppLocale.SYSTEM)
        assertSame(context, AppLocale.wrap(context))
    }

    @Test @Config(sdk = [28, 32])
    fun olderAndroidWrapsArabicAndReturnsToSystemWithoutChangingGlobalResources() {
        val original = context.resources.configuration.locales.toLanguageTags()
        AppLocale.save(context, AppLocale.ARABIC)
        val wrapped = AppLocale.wrap(context)
        assertEquals(Locale("ar"), wrapped.resources.configuration.locales[0])
        assertEquals(View.LAYOUT_DIRECTION_RTL, wrapped.resources.configuration.layoutDirection)
        assertEquals(original, context.resources.configuration.locales.toLanguageTags())
        AppLocale.save(context, AppLocale.SYSTEM)
        assertSame(context, AppLocale.wrap(context))
    }

    @Test @Config(sdk = [28, 29, 30, 31, 32])
    fun traditionalChineseWrapsResourcesOnOlderAndroid() {
        AppLocale.save(context, AppLocale.TRADITIONAL_CHINESE)
        val wrapped = AppLocale.wrap(context)
        assertEquals("zh-TW", wrapped.resources.configuration.locales.toLanguageTags())
        assertEquals("應用程式語言", wrapped.getString(R.string.language_app_language))
    }

    @Test @Config(sdk = [28, 32])
    fun systemTraditionalRegionsResolveTraditionalResourcesWithoutAnOverride() {
        AppLocale.save(context, AppLocale.SYSTEM)
        for (tag in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant")) {
            val systemContext = context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(tag))
                },
            )
            assertSame(systemContext, AppLocale.wrap(systemContext))
            assertEquals(tag, "應用程式語言", systemContext.getString(R.string.language_app_language))
        }
    }
}
