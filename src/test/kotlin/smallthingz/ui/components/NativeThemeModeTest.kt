package smallthingz.ui.components

import android.content.res.Configuration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeThemeModeTest {
    @Test fun systemReevaluatesOnlyTheNightMask() {
        val desk = Configuration.UI_MODE_TYPE_DESK
        assertFalse(NativeThemeMode.SYSTEM.isDark(desk or Configuration.UI_MODE_NIGHT_NO))
        assertTrue(NativeThemeMode.SYSTEM.isDark(desk or Configuration.UI_MODE_NIGHT_YES))
        assertFalse(NativeThemeMode.SYSTEM.isDark(desk))
    }

    @Test fun explicitAppearanceOverridesTheSystem() {
        assertFalse(NativeThemeMode.LIGHT.isDark(Configuration.UI_MODE_NIGHT_YES))
        assertTrue(NativeThemeMode.DARK.isDark(Configuration.UI_MODE_NIGHT_NO))
    }
}
