package smallthingz.ui.email

import org.junit.Assert.*
import org.junit.Test

class ReaderLinkStyleTest {
    @Test fun themeColorIsOpaqueAndZeroPaddedForTextAndFocus() {
        val css = ReaderLinkStyle.css(0xff0050aa.toInt())
        assertEquals(css, ReaderLinkStyle.css(0x0050aa))
        assertTrue(css.startsWith("a{color:#0050aa}"))
        assertTrue(css.contains("a[href]:focus-visible{outline:2px solid #0050aa;outline-offset:2px}"))
    }

    @Test fun paddedActionsFitWithoutTurningInlineLinksIntoButtons() {
        val css = ReaderLinkStyle.css(0)
        val rules = css.substringAfter("a[href]{").substringBefore('}').split(';')
        assertTrue(rules.containsAll(listOf("box-sizing:border-box", "max-width:100%",
            "min-width:0", "overflow-wrap:anywhere", "text-underline-offset:0.16em")))
        for (forbidden in listOf("display:", "white-space:", "background:", "text-decoration:", "!important")) {
            assertFalse(forbidden, css.contains(forbidden))
        }
    }

    @Test fun darkThemeOnlyFillsActionsWithoutAnExplicitSurface() {
        val css = ReaderLinkStyle.darkActions(0x102, 0xff123abc.toInt(), 0xffffff)
        assertTrue(css.contains("""a[href]:not([style*="display:"])"""))
        assertTrue(css.contains("""[style*="display:"]:not([style*="background-color:"])"""))
        assertTrue(css.contains("background-color:#123abc!important;color:#ffffff!important"))
        assertTrue(css.contains("color:#000102!important"))
        assertTrue(css.contains("a[href] span{color:inherit!important}"))
    }
}
