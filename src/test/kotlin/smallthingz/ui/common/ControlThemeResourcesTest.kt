package smallthingz.ui.common

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import java.lang.reflect.Modifier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeColorSchemeResolver
import smallthingz.ui.components.NativeThemeMode
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.unit.Density

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class ControlThemeResourcesTest {
    private class Fixture {
        private val base = RuntimeEnvironment.getApplication()
        val light = NativeColorScheme.fallback(false)
        val dark = NativeColorScheme.fallback(true)
        val observations = mutableListOf<Boolean>()
        val appearance = NativeUiAppearance(colorScheme = NativeColorSchemeResolver { isDark, _, _ ->
            observations += isDark
            if (isDark) dark else light
        })

        fun context(dark: Boolean, fontScale: Float = 1f, densityDpi: Int = 160): Context =
            base.createConfigurationContext(Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
                this.fontScale = fontScale
                this.densityDpi = densityDpi
            })
    }

    @Test fun resolvedPublicResourcesAreTheSameObjectsUsedByCommonControls() {
        val f = Fixture()
        val theme = ControlTheme.resolve(f.context(false), NativeThemeMode.SYSTEM, f.appearance)
        assertSame(f.appearance, theme.uiAppearance)
        assertSame(f.light, theme.palette)
        assertSame(theme.appearance, theme.uiAppearance)
        assertSame(theme.colors, theme.palette)
        assertSame(theme.density, theme.textDensity)
        assertSame(theme.fontResolver, theme.sharedFontResolver)
        assertEquals(1f, theme.textDensity.fontScale, 0f)

        // Reading resources does not resolve again or allocate another window snapshot.
        repeat(8) {
            assertSame(f.light, theme.palette)
            assertSame(theme.density, theme.textDensity)
            assertSame(theme.fontResolver, theme.sharedFontResolver)
        }
        assertEquals(listOf(false), f.observations)
    }

    @Test fun paletteOnlyRefreshUsesExplicitModeAndRetainsTypography() {
        val f = Fixture()
        val day = f.context(false)
        val before = ControlTheme.resolve(day, NativeThemeMode.SYSTEM, f.appearance)
        assertSame(before, before.refreshPalette(day, NativeThemeMode.LIGHT))
        val changed = before.refreshPalette(day, NativeThemeMode.DARK)
        assertNotSame(before, changed)
        assertSame(f.dark, changed.palette)
        assertSame(f.light, before.palette)
        assertSame(before.uiAppearance, changed.uiAppearance)
        assertSame(before.textDensity, changed.textDensity)
        assertSame(before.sharedFontResolver, changed.sharedFontResolver)
        assertEquals(listOf(false, false, true), f.observations)
    }

    @Test fun typographyAndWholeRefreshRespectCurrentWindowConfiguration() {
        val f = Fixture()
        val before = ControlTheme.resolve(f.context(false), NativeThemeMode.SYSTEM, f.appearance)
        val newWindow = f.context(true, fontScale = 1.75f, densityDpi = 240)

        val textOnly = before.refreshTypography(newWindow)
        assertSame(f.light, textOnly.palette)
        assertSame(before.uiAppearance, textOnly.uiAppearance)
        assertNotSame(before.textDensity, textOnly.textDensity)
        assertNotSame(before.sharedFontResolver, textOnly.sharedFontResolver)
        assertEquals(1.75f, textOnly.textDensity.fontScale, 0f)
        assertEquals(newWindow.resources.displayMetrics.density, textOnly.textDensity.density, 0f)
        assertEquals(listOf(false), f.observations)

        val all = before.refresh(newWindow, NativeThemeMode.SYSTEM)
        assertSame(f.dark, all.palette)
        assertSame(f.appearance, all.uiAppearance)
        assertEquals(1.75f, all.textDensity.fontScale, 0f)
        assertEquals(newWindow.resources.displayMetrics.density, all.textDensity.density, 0f)
        assertNotSame(before.sharedFontResolver, all.sharedFontResolver)
        assertEquals(1f, before.textDensity.fontScale, 0f)
        assertEquals(listOf(false, true), f.observations)
    }

    @Test fun accessorsAreAdditiveReadOnlyJvmApi() {
        val clazz = ControlTheme::class.java
        val getters = mapOf(
            "getUiAppearance" to NativeUiAppearance::class.java,
            "getPalette" to NativeColorScheme::class.java,
            "getTextDensity" to Density::class.java,
            "getSharedFontResolver" to FontFamily.Resolver::class.java,
        )
        for ((name, type) in getters) {
            val method = clazz.getMethod(name)
            assertTrue(Modifier.isPublic(method.modifiers))
            assertEquals(type, method.returnType)
            assertFalse(clazz.methods.any { it.name == name.replaceFirst("get", "set") })
        }
        // Existing Kotlin-internal getters are still present, with the original
        // module-mangled JVM names. No visibility change to their declarations.
        for (prefix in listOf("getAppearance", "getColors", "getDensity", "getFontResolver")) {
            assertTrue(clazz.declaredMethods.any { it.name.startsWith(prefix + "$") })
        }
    }
}
