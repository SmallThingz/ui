package smallthingz.ui.email

import org.junit.Assert.*
import org.junit.Test

class ReaderImageFallbackTest {
    private val href = "https://example.org/go?q=1&amp;other=2"
    private val alt = "Open &lt;invoice&gt; &amp; &quot;42&quot;"
    private val align = "<p align=\"center\" style=\"margin:0;max-width:100%;\">"
    private val anchor = "<a href=\"$href\">"
    private val prefix = "before<!--bm-image:synthetic-->"
    private val pair = "<!--bm-link-fallback-->$align$anchor$alt</a></p><!--/bm-link-fallback-->"
    private val body = prefix + pair + "after"
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGMQaPgARwzEcQBiUhgBrsojNwAAAABJRU5ErkJggg=="
    private val raster = "$align$anchor<img src=\"data:image/png;base64,$png\" alt=\"$alt\" style=\"box-sizing:border-box;max-width:100%;height:auto;vertical-align:middle;width:120px;\"></a></p>"

    @Test fun absentOrUnavailableResponseKeepsReadableLabelAndFollowingContent() {
        val missing = ReaderImageFallback.decide(body, prefix.length, "\n", 0, 0)
        assertFalse(missing.emitReplacement)
        assertEquals(prefix.length, missing.nextBodyOffset)
        assertEquals(pair + "after", body.substring(missing.nextBodyOffset))
        val malformed = ReaderImageFallback.decide(body, prefix.length, "not image", 0, 9)
        assertEquals(missing, malformed)
    }

    @Test fun exactTypedRasterConsumesOnlyItsPairWithoutDuplicatingLink() {
        val framed = "\n$raster\nfollowing slot"
        val loaded = ReaderImageFallback.decide(body,prefix.length,framed,1,1+raster.length)
        assertTrue(loaded.emitReplacement)
        assertEquals(prefix.length + pair.length, loaded.nextBodyOffset)
        assertEquals("after",body.substring(loaded.nextBodyOffset))
        val unalignedPair = pair.replace(align,"").replace("</p>","")
        val unalignedRaster = raster.replace(align,"").replace("</p>","")
        val unaligned = ReaderImageFallback.decide(prefix+unalignedPair+"after",prefix.length,unalignedRaster,0,unalignedRaster.length)
        assertTrue(unaligned.emitReplacement)
        assertEquals(prefix.length+unalignedPair.length,unaligned.nextBodyOffset)
    }

    @Test fun mismatchedLinkLabelAlignmentOrUnexpectedImageGrammarCannotRetirePair() {
        for (wrong in listOf(raster.replace(href,"https://example.org/other"),
            raster.replace(alt,"Other"),
            raster.replace(align,align.replace("center","left")),
            raster.replace("data:image/png","https://assets.example.org/png"),
            raster.replace("png;base64,$png","png;base64,"),
            raster.replace("width:120px;","position:absolute;"),
            raster.replace("</a>","</a><a href=\"https://example.org/other\"></a>"))) {
            val denied = ReaderImageFallback.decide(body,prefix.length,wrong,0,wrong.length)
            assertFalse(denied.emitReplacement)
            assertEquals(prefix.length,denied.nextBodyOffset)
        }
        val nested = pair.replace(alt,"<a href=\"https://example.org/other\">nested</a>")
        val invalidPair = prefix + nested + "after"
        assertFalse(ReaderImageFallback.decide(invalidPair,prefix.length,raster,0,raster.length).emitReplacement)
        val missingEnd = body.replace("<!--/bm-link-fallback-->","")
        assertFalse(ReaderImageFallback.decide(missingEnd,prefix.length,raster,0,raster.length).emitReplacement)
        val huge = body.replace(alt,"x".repeat(20000))
        assertFalse(ReaderImageFallback.decide(huge,prefix.length,raster,0,raster.length).emitReplacement)
    }

    @Test fun ordinaryMarkersKeepOldReplacementAndUnprocessedSlotsKeepTheirLabel() {
        val ordinary = prefix + "ordinary body"
        assertEquals(ReaderImageFallback.Decision(prefix.length,true),
            ReaderImageFallback.decide(ordinary,prefix.length,raster,0,raster.length))
        // The existing marker collector stops after 32. No decision is ever
        // made for slot 33; copying the remaining source leaves its fallback.
        val marker = "<!--bm-image:synthetic-->"
        val original = (marker+pair).repeat(33)+"tail"
        var offset = 0
        repeat(32) {
            val result = ReaderImageFallback.decide(original, offset+marker.length,raster,0,raster.length)
            assertTrue(result.emitReplacement)
            offset = result.nextBodyOffset
        }
        assertEquals(marker+pair+"tail",original.substring(offset))
    }
}
