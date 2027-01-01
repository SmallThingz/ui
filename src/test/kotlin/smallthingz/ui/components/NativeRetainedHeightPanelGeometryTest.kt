package smallthingz.ui.components

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.view.View
import android.view.Choreographer
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowChoreographer

/** Actual Android retained panel + its shared motion, real Choreographer delivery, no fake geometry. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeRetainedHeightPanelGeometryTest {
    private val frameClock = RetainedGeometryTestFrameClock()
    private class DynamicChild(context: Context, initial: Int = 128) : View(context) {
        var wantedHeight = initial
            set(value) { field = value; requestLayout() }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), wantedHeight)
        }
    }

    private fun layout(panel: NativeRetainedHeightPanel, width: Int = 360) {
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        panel.layout(0, 0, width, panel.measuredHeight)
    }

    private fun frame(panel: NativeRetainedHeightPanel, width: Int = 360) {
        frameClock.step()
        if (panel.visibility != View.GONE) layout(panel, width)
    }

    private fun until(panel: NativeRetainedHeightPanel, width: Int = 360, ready: () -> Boolean) {
        val started = System.nanoTime()
        repeat(180) {
            if (ready()) return
            frame(panel, width)
            assertTrue("real monotonic settlement budget 2.88s", System.nanoTime() - started <= 2_880_000_000L)
        }
        assertTrue("real retained panel did not settle within 2.88s: height=${panel.height} measured=${panel.measuredHeight} visibility=${panel.visibility} window=${panel.windowVisibility} shown=${panel.isShown} attached=${panel.isAttachedToWindow} expanded=${panel.expanded} acceptsActions=${panel.acceptsActions}", ready())
    }

    private fun withHost(block: (Activity, FrameLayout, (Float) -> Unit) -> Unit) {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val host = FrameLayout(activity)
        val prior = ValueAnimator.getDurationScale()
        val method = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val setScale: (Float) -> Unit = { method.invoke(null, it); Unit }
        try {
            activity.setContentView(host)
            owner.visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 360, 600)
            setScale(1f)
            assertTrue(host.isAttachedToWindow && host.isShown && ValueAnimator.areAnimatorsEnabled())
            assertEquals(View.VISIBLE, host.windowVisibility)
            frameClock.configure() // Actual Activity/ViewRoot is already attached and focused.
            block(activity, host, setScale)
        } finally {
            frameClock.restore()
            owner.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            setScale(prior)
        }
    }

    @Test fun sameFrameGrowthAndShrinkRetainExactPoseAndChild() = withHost { activity, host, _ ->
        for (height in listOf(260, 48)) {
            val child = DynamicChild(activity)
            var hidden = 0
            val panel = NativeRetainedHeightPanel(child, 8) { hidden++ }
            host.addView(panel, FrameLayout.LayoutParams(-1, -2))
            try {
                panel.show(true, true)
                layout(panel)
                until(panel) { panel.height in 1 until 136 }
                val before = panel.height
                child.wantedHeight = height
                layout(panel)
                assertEquals("same framework frame retarget", before, panel.height)
                assertSame(child, panel.getChildAt(0))
                assertEquals(1f, child.alpha, 0f)
                assertFalse(panel.acceptsActions)
                until(panel) { panel.height == height + 8 && panel.acceptsActions }
                assertEquals(0, hidden)
                // A settled expanded panel reflows continuously without
                // unnecessarily retiring already admitted controls.
                child.wantedHeight = height + 40
                layout(panel)
                assertEquals(height + 8, panel.height)
                assertTrue(panel.acceptsActions)
                until(panel) { panel.height == height + 48 }
                assertSame(child, panel.getChildAt(0))
            } finally {
                panel.close()
                host.removeView(panel)
            }
        }
    }

    @Test fun reversalKeepsPoseInputAndExactlyOneHiddenCleanup() = withHost { activity, host, _ ->
        val child = DynamicChild(activity)
        var retired = 0
        val panel = NativeRetainedHeightPanel(child, 8) { retired++ }
        host.addView(panel, FrameLayout.LayoutParams(-1, -2))
        try {
            panel.show(true, true); layout(panel)
            until(panel) { panel.height in 1 until 136 }
            val before = panel.height
            panel.show(false, true); layout(panel)
            assertEquals(before, panel.height)
            assertFalse(panel.acceptsActions)
            panel.show(true, true); layout(panel)
            assertEquals(before, panel.height)
            until(panel) { panel.height == 136 && panel.acceptsActions }
            assertEquals(0, retired)
            panel.show(false, true)
            until(panel) { panel.visibility == View.GONE }
            assertFalse(panel.acceptsActions)
            assertEquals(1, retired)
            repeat(12) { frame(panel) }
            assertEquals(1, retired)
            assertSame(child, panel.getChildAt(0))
            assertEquals(1f, child.alpha, 0f)
        } finally { panel.close(); host.removeView(panel) }
    }

    @Test fun settledAncestorFollowsNestedLiveMeasuredGeometryWithoutSecondSpring() = withHost { activity, host, _ ->
        val child = DynamicChild(activity)
        var innerHidden = 0
        val inner = NativeRetainedHeightPanel(child, 4) { innerHidden++ }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(DynamicChild(activity, 32), LinearLayout.LayoutParams(-1, -2))
            addView(inner, LinearLayout.LayoutParams(-1, -2))
        }
        val outer = NativeRetainedHeightPanel(content, 8) {}
        host.addView(outer, FrameLayout.LayoutParams(-1, -2))
        try {
            outer.show(true, false); layout(outer)
            assertEquals(40, outer.height)
            assertTrue(outer.acceptsActions)
            // Enable normal animation for subsequent owner updates.
            outer.show(true, true)
            inner.show(true, true); layout(outer)
            var movingFrames = 0
            repeat(180) {
                frame(outer)
                if (inner.height in 1 until 132) movingFrames++
                assertEquals(8 + content.measuredHeight, outer.height)
                assertTrue(outer.acceptsActions)
            }
            assertTrue(movingFrames > 0)
            assertEquals(172, outer.height)
            assertTrue(inner.acceptsActions)
            assertSame(child, inner.getChildAt(0))
            assertEquals(1f, child.alpha, 0f)
            // Terminal GONE skips child.onMeasure. The ancestor must follow
            // this real final layout too, not launch a residual second spring.
            inner.show(false, true)
            var collapseFrames = 0
            repeat(180) {
                frame(outer)
                if (inner.visibility == View.VISIBLE && inner.height in 1 until 132) collapseFrames++
                assertEquals(8 + content.measuredHeight, outer.height)
                assertTrue(outer.acceptsActions)
            }
            assertTrue(collapseFrames > 0)
            assertEquals(View.GONE, inner.visibility)
            assertEquals(40, outer.height)
            assertEquals(1, innerHidden)
            assertFalse(inner.acceptsActions)
            assertSame(child, inner.getChildAt(0))
            repeat(12) { frame(outer); assertEquals(40, outer.height) }
            assertEquals(1, innerHidden)
        } finally { inner.close(); outer.close(); host.removeView(outer) }
    }

    @Test fun inFlightRtlWidthDependentMeasureRetargetKeepsPresentedGeometry() = withHost { activity, host, _ ->
        val flags = activity.applicationInfo.flags
        activity.applicationInfo.flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        host.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val child = object : View(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                setMeasuredDimension(w, if (w >= 360) 128 else 200)
            }
        }
        val panel = NativeRetainedHeightPanel(child, 8) {}
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        host.addView(panel, FrameLayout.LayoutParams(-1, -2))
        try {
            panel.show(true, true); layout(panel)
            until(panel) { panel.height in 1 until 136 }
            val before = panel.height
            // Real host remeasure/layout and width-dependent child remeasure at
            // the same frame; no animation clock advance between observations.
            host.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 300, 600)
            layout(panel, 300)
            assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
            assertEquals(View.LAYOUT_DIRECTION_RTL, child.layoutDirection)
            assertEquals(300, host.width)
            assertEquals(300, panel.width)
            assertEquals(0, child.left)
            assertEquals(300, child.right)
            assertEquals(200, child.measuredHeight)
            assertEquals(before, panel.height)
            assertSame(child, panel.getChildAt(0))
            assertEquals(1f, child.alpha, 0f)
            until(panel, 300) { panel.height == 208 && panel.acceptsActions }
            assertSame(child, panel.getChildAt(0))
        } finally {
            panel.close();host.removeView(panel)
            activity.applicationInfo.flags = flags
        }
    }

    @Test fun hiddenAndReducedMotionSettleWithoutReplacingRetainedChild() = withHost { activity, host, setScale ->
        val child = DynamicChild(activity)
        var hidden = 0
        val panel = NativeRetainedHeightPanel(child, 8) { hidden++ }
        host.addView(panel, FrameLayout.LayoutParams(-1, -2))
        try {
            panel.show(true, true); layout(panel)
            until(panel) { panel.height in 1 until 136 }
            host.visibility = View.GONE
            assertFalse(panel.acceptsActions)
            repeat(12) { frame(panel) }
            host.visibility = View.VISIBLE
            layout(panel, 300)
            assertEquals(136, panel.height)
            assertSame(child, panel.getChildAt(0))
            assertEquals(1f, child.alpha, 0f)
            panel.show(false, true)
            setScale(0f); frame(panel)
            assertEquals(View.GONE, panel.visibility)
            assertEquals(1, hidden)
            assertSame(child, panel.getChildAt(0))
        } finally { panel.close(); host.removeView(panel) }
    }
}

/** Existing suite's paused Choreographer policy, with a real independent callback witness. */
internal class RetainedGeometryTestFrameClock {
    private lateinit var oldDelay: Duration
    private var oldPaused = false
    private var configured = false
    private var last: Long? = null
    private val witnessed = mutableListOf<Long>()
    fun configure() {
        check(!configured)
        oldDelay = ShadowChoreographer.getFrameDelay()
        oldPaused = ShadowChoreographer.isPaused()
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        configured = true
        last = null
        witnessed.clear()
    }
    fun restore() {
        if (!configured) return
        configured = false
        println("RETAINED_GEOMETRY_ACTUAL_FRAME_WITNESSES ${witnessed.joinToString(",")}")
        ShadowChoreographer.setFrameDelay(oldDelay)
        ShadowChoreographer.setPaused(oldPaused)
    }
    fun step() {
        check(configured)
        val choreographer = Choreographer.getInstance()
        val times = mutableListOf<Long>()
        val witness = Choreographer.FrameCallback { times += it }
        choreographer.postFrameCallback(witness)
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            assertEquals("one actual posted frame", 1, times.size)
            val time = times.single()
            last?.let {
                val elapsed = time - it
                assertTrue("actual chronological 16ms or missed-one-frame 32ms witness; delta=$elapsed", elapsed == 16_000_000L || elapsed == 32_000_000L)
            }
            last = time
            witnessed += time
        } finally { choreographer.removeFrameCallback(witness) }
    }
}
