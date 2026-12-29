package app.smallthingz.bettermail

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.forEach
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

/** The reader itself belongs to system Back. Keep at most one landed and one incoming preview. */
internal class MessageSwipe(
    private val ui: MainActivity,
    private val host: MessageReader,
    private val current: () -> JSONObject?,
    private val adjacent: (Int) -> JSONObject? = ui::adjacentMessage,
    private val navigate: (Int) -> Unit = ui::stepMessage,
    private val preview: (JSONObject) -> Pair<View, TextView>
) {
    private val slop = ViewConfiguration.get(ui).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var grabbedAt: Float? = null
    private var settlingCommit = false
    private var origin: JSONObject? = null
    private var target: JSONObject? = null
    private var step = 0
    private var pane: View? = null
    private var cover: View? = null
    private var landed: JSONObject? = null
    private var peek: Job? = null
    private var animation: ValueAnimator? = null
    val covering get() = cover != null
    val transitioning get() = covering || pane != null

    fun intercept(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val edges = ViewCompat.getRootWindowInsets(host)?.getInsets(WindowInsetsCompat.Type.systemGestures())
                val margin = ui.dp(24)
                val edge = event.x <= maxOf(margin, edges?.left ?: 0) ||
                    host.width - event.x <= maxOf(margin, edges?.right ?: 0)
                if (animation != null) {
                    // A second finger gesture can take over without snapping to either end.
                    if (!edge && valid()) {
                        stopAnimation()
                        grabbedAt = event.x
                        startX = event.x - (checkNotNull(pane).translationX - step * host.width)
                        startY = event.y
                        host.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    return true
                }
                startX = event.x
                startY = event.y
                origin = if (edge) null else current()
            }
            MotionEvent.ACTION_MOVE -> if (origin != null) {
                val dx = event.x - startX
                val dy = abs(event.y - startY)
                if (event.pointerCount != 1 || event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout())
                    origin = null
                else if (maxOf(abs(dx), dy) > slop) {
                    if (abs(dx) > 1.5f * dy && current() === origin && begin(if (dx < 0) 1 else -1)) {
                        move(dx)
                        return true
                    }
                    origin = null
                }
            }
            else -> origin = null
        }
        return covering
    }

    private fun begin(direction: Int): Boolean {
        val row = adjacent(direction) ?: return false
        discardPane()
        step = direction
        target = row
        val (view, body) = preview(row)
        pane = view
        host.addView(view, -1, -1)
        host.parent?.requestDisallowInterceptTouchEvent(true)
        peek = ui.lifecycleScope.launch {
            val text = ui.model.peekMessage(row)?.label("body").orEmpty()
            if (pane === view && valid() && text.isNotBlank()) body.text = text
        }
        return true
    }

    fun touch(event: MotionEvent): Boolean {
        if (pane == null) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) intercept(event)
            else if (event.actionMasked != MotionEvent.ACTION_DOWN) origin = null
            return true
        }
        if (animation != null) return true
        val dx = event.x - startX
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - (grabbedAt ?: event.x)) > slop) grabbedAt = null
                if (step * dx > slop) begin(-step)
                move(dx)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> settle(false)
            MotionEvent.ACTION_UP -> {
                val commit = if (grabbedAt != null) settlingCommit else
                    -step * dx >= minOf(ui.dp(96), host.width / 3) && abs(dx) > abs(event.y - startY)
                settle(commit && valid())
            }
        }
        return true
    }

    private fun valid() = origin != null && current() === origin && adjacent(step) === target

    private fun move(dx: Float) {
        val width = host.width.toFloat()
        val offset = -step * (-step * dx).coerceIn(0f, width)
        host.forEach { it.translationX = if (it === pane) offset + step * width else offset }
        host.senderHeading.alpha = 1f - abs(offset) / width.coerceAtLeast(1f)
    }

    private fun settle(commit: Boolean) {
        grabbedAt = null
        settlingCommit = commit
        val from = (pane ?: return).translationX - step * host.width
        val to = if (commit) -step * host.width.toFloat() else 0f
        fun finish() {
            animation = null
            if (!commit || !valid()) {
                discardPane()
                restore()
                if (covering && host.documentVisible()) documentReady(ui.model.page.value)
                return
            }
            cover?.let(host::removeView)
            cover = pane
            landed = target
            pane = null
            discardPane()
            restore()
            host.previewSender(landed)
            navigate(step)
            // The list dispatches navigation on the next frame.
            host.removeCallbacks(checkLoad)
            val owner = cover
            host.postOnAnimation { if (owner === cover) host.postDelayed(checkLoad, 100) }
        }
        if (!ValueAnimator.areAnimatorsEnabled() || from == to) {
            move(to)
            return finish()
        }
        animation = ValueAnimator.ofFloat(from, to).apply {
            duration = 100L + (120 * abs(to - from) / host.width.coerceAtLeast(1)).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener { move(it.animatedValue as Float) }
            doOnEnd { finish() }
        }
        animation?.start()
    }

    private val checkLoad = object : Runnable {
        override fun run() {
            if (!covering || !ui.model.reading) return
            if (ui.model.navigationWaiting || ui.model.busy.value || pane != null) host.postDelayed(this, 100)
            else if (host.documentVisible()) reset()
        }
    }

    private fun matches(page: JSONObject): Boolean {
        val row = landed ?: return false
        if (page !== ui.model.page.value) return false
        if (row.has("accountIndex")) return ui.model.readerRow(listOf(row)) === row
        val selected = page.optJSONArray("rows")?.optJSONObject(page.optInt("selected", -1)) ?: return false
        return selected === row || row.label("key").isNotBlank() && row.opt("key") == selected.opt("key")
    }

    // A reply to the previous swipe can replace every row object during this drag.
    fun displayed(page: JSONObject) {
        if (origin == null || !matches(page)) return
        if (pane != null) {
            val next = adjacent(step) ?: return
            val old = target ?: return
            if (next !== old && (old.label("key").isBlank() || next.opt("key") != old.opt("key") ||
                next.opt("accountIndex") != old.opt("accountIndex") || next.opt("folder") != old.opt("folder"))) return
            target = next
        }
        origin = page
    }

    fun documentReady(page: JSONObject) {
        if (pane != null || !covering) return
        if (matches(page)) {
            val owner = cover
            host.postOnAnimation {
                if (cover === owner && pane == null && matches(page) && host.documentVisible()) reset()
            }
        } else if (page === ui.model.page.value) {
            host.removeCallbacks(checkLoad)
            host.postDelayed(checkLoad, 100)
        }
    }

    private fun discardPane() {
        peek?.cancel()
        peek = null
        target = null
        pane?.let(host::removeView)
        pane = null
    }

    private fun restore() {
        origin = null
        host.forEach { it.translationX = 0f }
        host.senderHeading.alpha = 1f
    }

    private fun stopAnimation() {
        animation?.removeAllListeners()
        animation?.cancel()
        animation = null
    }

    fun reset() {
        origin = null
        grabbedAt = null
        if (!covering && pane == null) return
        host.removeCallbacks(checkLoad)
        stopAnimation()
        discardPane()
        if (covering) host.previewSender(null)
        cover?.let(host::removeView)
        cover = null
        landed = null
        restore()
    }
}
