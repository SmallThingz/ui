package smallthingz.ui.reverb

import org.junit.Assert.*
import org.junit.Test

class ReverbBrowserDownloadsTest {
    private fun row(state: ReverbDownloadState, pause: Boolean = false, resume: Boolean = false,
        open: Boolean = false, total: Long? = 10) = ReverbDownloadRow("fixture", 7, "file.bin",
        2, total, state, "status", "bytes", pause, resume, open)

    @Test fun compactRoutineStatusNeverHidesEssentialOrIndeterminateState() {
        ReverbDownloadState.entries.forEach { state ->
            val item = row(state)
            assertTrue(item.showStatusLine(compactRoutineStatus = false))
            assertEquals(state != ReverbDownloadState.ACTIVE, item.showStatusLine(compactRoutineStatus = true))
        }
        assertTrue(row(ReverbDownloadState.ACTIVE, total = null).showStatusLine(true))
        assertTrue(row(ReverbDownloadState.ACTIVE).copy(progressText = "").showStatusLine(true))
    }

    @Test fun resumeAndPauseAreNeverAdvertisedWithoutExactCapability() {
        assertEquals(listOf(ReverbDownloadAction.CANCEL), row(ReverbDownloadState.ACTIVE).actions())
        assertEquals(listOf(ReverbDownloadAction.PAUSE, ReverbDownloadAction.CANCEL),
            row(ReverbDownloadState.ACTIVE, pause = true).actions())
        assertEquals(listOf(ReverbDownloadAction.RESTART, ReverbDownloadAction.DISCARD),
            row(ReverbDownloadState.PAUSED).actions())
        assertEquals(listOf(ReverbDownloadAction.RESUME, ReverbDownloadAction.DISCARD),
            row(ReverbDownloadState.PAUSED, resume = true).actions())
        assertEquals(listOf(ReverbDownloadAction.RETRY, ReverbDownloadAction.DISCARD),
            row(ReverbDownloadState.INTERRUPTED, resume = true).actions())
        assertEquals(listOf(ReverbDownloadAction.READMIT_LINK, ReverbDownloadAction.DISCARD),
            row(ReverbDownloadState.WAITING_LINK).actions())
        assertEquals(listOf(ReverbDownloadAction.REVIEW), row(ReverbDownloadState.STORAGE_UNCERTAIN).actions())
        assertEquals(listOf(ReverbDownloadAction.REMOVE), row(ReverbDownloadState.COMPLETE).actions())
        assertEquals(listOf(ReverbDownloadAction.OPEN, ReverbDownloadAction.REMOVE),
            row(ReverbDownloadState.COMPLETE, open = true).actions())
        assertNull(row(ReverbDownloadState.ACTIVE, total = null).progress)
        assertEquals(.2f, row(ReverbDownloadState.ACTIVE).progress!!, .00001f)
        assertThrows(IllegalArgumentException::class.java) { row(ReverbDownloadState.QUEUED, pause = true) }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(application = android.app.Application::class, sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ReverbBrowserDownloadsPanelHostTest {
    @Test fun compactRowsKeepProgressAndSemanticStatusWithDefaultUnchanged() {
        val controller = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val activity = controller.get()
        val theme = ReverbDesign.theme(activity, false)
        val labels = ReverbDownloadLabels("Downloads", "Back", "No downloads",
            ReverbDownloadAction.entries.associateWith { it.name })
        val ordinary = ReverbBrowserPanelDownloads(activity, theme, labels)
        val compact = ReverbBrowserPanelDownloads(activity, theme, labels, compactRoutineStatus = true)
        fun descendants(view: android.view.View): List<android.view.View> = buildList {
            add(view)
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount)
                addAll(descendants(view.getChildAt(i)))
        }
        fun textView(panel: ReverbBrowserPanelDownloads, value: String) =
            descendants(panel).filterIsInstance<smallthingz.ui.text.view.ParagraphView>().single { it.getText() == value }
        val active = ReverbDownloadRow("job", 1, "file.bin", 2, 10,
            ReverbDownloadState.ACTIVE, "Downloading", "2 / 10", pauseEligible = true)
        try {
            ordinary.bindRows(listOf(active))
            assertEquals(android.view.View.VISIBLE, textView(ordinary, "Downloading").visibility)
            assertNull(androidx.core.view.ViewCompat.getStateDescription(textView(ordinary, "file.bin")))
            activity.setContentView(compact)
            controller.windowFocusChanged(true)
            compact.bindRows(listOf(active))
            assertEquals(android.view.View.GONE, textView(compact, "Downloading").visibility)
            val name = textView(compact, "file.bin")
            assertEquals("Downloading", androidx.core.view.ViewCompat.getStateDescription(name))
            assertEquals("Downloading", androidx.core.view.accessibility.AccessibilityNodeInfoCompat.wrap(
                requireNotNull(name.createAccessibilityNodeInfo())).stateDescription)
            assertEquals(android.view.View.VISIBLE, textView(compact, "2 / 10").visibility)
            val progress = descendants(compact).filterIsInstance<smallthingz.ui.components.NativeDeterminateLinearProgress>().single()
            compact.bindRows(listOf(active.copy(bytes = 3, progressText = "3 / 10")))
            assertSame(progress, descendants(compact).filterIsInstance<smallthingz.ui.components.NativeDeterminateLinearProgress>().single())
            val uncertain = active.copy(revision = 2, state = ReverbDownloadState.STORAGE_UNCERTAIN,
                statusText = "Check save location", pauseEligible = false)
            compact.bindRows(listOf(uncertain))
            assertEquals(android.view.View.VISIBLE, textView(compact, "Check save location").visibility)
            assertNull(androidx.core.view.ViewCompat.getStateDescription(name))
            assertEquals(listOf(ReverbDownloadAction.REVIEW), uncertain.actions())
        } finally {
            ordinary.close(); compact.close(); controller.pause().stop().destroy()
        }
    }

    @Test fun progressRetainsNativeRowsAndScrollAndCloseRetiresControls() {
        val controller = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val activity = controller.get()
        val panel = ReverbBrowserPanelDownloads(activity, ReverbDesign.theme(activity, false),
            ReverbDownloadLabels("Downloads", "Back", "No downloads", ReverbDownloadAction.entries.associateWith { it.name }))
        try {
            activity.setContentView(panel)
            controller.windowFocusChanged(true)
            val rows = List(12) { i -> ReverbDownloadRow("job-$i", 1, "fixture-$i.bin", 4, 10,
                ReverbDownloadState.ACTIVE, "Downloading", "4 / 10", pauseEligible = true) }
            panel.bindRows(rows)
            fun layout() {
                panel.measure(android.view.View.MeasureSpec.makeMeasureSpec(360, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(640, android.view.View.MeasureSpec.EXACTLY))
                panel.layout(0,0,360,640)
            }
            fun descendants(view: android.view.View): List<android.view.View> = buildList {
                add(view)
                if (view is android.view.ViewGroup) for (i in 0 until view.childCount)
                    addAll(descendants(view.getChildAt(i)))
            }
            layout()
            val scroll = descendants(panel).filterIsInstance<android.widget.ScrollView>().single()
            val buttons = descendants(panel).filterIsInstance<smallthingz.ui.components.NativeMaterialButtonView>()
            assertEquals(24, buttons.size)
            val progress = descendants(panel).filterIsInstance<smallthingz.ui.components.NativeDeterminateLinearProgress>()
            assertEquals(12, progress.size)
            scroll.scrollTo(0,100)
            assertTrue(scroll.scrollY > 0)
            val oldScroll = scroll.scrollY
            panel.bindRows(rows.map { it.copy(bytes = 5, progressText = "5 / 10") })
            layout()
            assertEquals(oldScroll, scroll.scrollY)
            assertEquals(buttons, descendants(panel).filterIsInstance<smallthingz.ui.components.NativeMaterialButtonView>())
            assertEquals(progress, descendants(panel).filterIsInstance<smallthingz.ui.components.NativeDeterminateLinearProgress>())
            panel.close()
            assertTrue(descendants(panel).filterIsInstance<smallthingz.ui.components.NativeMaterialButtonView>().isEmpty())
        } finally { panel.close(); controller.pause().stop().destroy() }
    }
}
