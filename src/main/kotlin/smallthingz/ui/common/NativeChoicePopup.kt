package smallthingz.ui.common

import android.content.Context
import android.view.Choreographer
import android.view.View
import android.view.ViewTreeObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.plus
import smallthingz.ui.MotionDurationScale
import smallthingz.ui.components.NativeMenuChoices
import smallthingz.ui.components.NativeMenuIcons
import smallthingz.ui.components.NativePopupMenu
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.interaction.view.readCachedAnimatorDurationScale
import smallthingz.ui.platform.AndroidUiFrameClock
import smallthingz.ui.scroll.NativeVerticalScrollState

/** An explicit anchored menu, not the scrolling value wheel. One owner per screen. */
class NativeChoicePopup(private val theme: ControlTheme, private val canUse: () -> Boolean) : AutoCloseable {
    private inner class Session(val anchor: View, val window: NativePopupMenu<MaterialRoundedIcon>,
        val terminal: () -> Unit) {
        val root = anchor.rootView
        val token = anchor.windowToken
        val observer = anchor.viewTreeObserver
        val lifecycle = anchor.findViewTreeLifecycleOwner()?.lifecycle
        var retired = false
        var accepting = false
        var terminalObserved = false
        var accepted: (() -> Unit)? = null
        var delivered = false
        val delivery = Runnable { deliver(this) }
        // Existing native toolbar accepted-focus policy: abandon only, never
        // a timed delivery or readiness guess if another owner takes focus.
        val abandon = Runnable { retire(this) }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) scheduleDelivery(this)
        }
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { retire(this@Session) }
        }
        val life = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY) retire(this)
        }
        fun observe() {
            anchor.addOnAttachStateChangeListener(attach)
            observer.addOnWindowFocusChangeListener(focus)
            lifecycle?.addObserver(life)
        }
        fun unobserve() {
            anchor.removeCallbacks(delivery)
            anchor.removeCallbacks(abandon)
            anchor.removeOnAttachStateChangeListener(attach)
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focus)
            val currentObserver = anchor.viewTreeObserver
            if (currentObserver !== observer && currentObserver.isAlive)
                currentObserver.removeOnWindowFocusChangeListener(focus)
            lifecycle?.removeObserver(life)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Session? = null
    private var closed = false
    val isShowing: Boolean get() = session?.window?.parent != null

    fun <T> show(anchor: View, choices: NativeMenuChoices<T>, onTerminal: () -> Unit = {},
                 onSelected: (T) -> Unit): Boolean {
        dismiss()
        if (closed || session != null || !canUse() || !anchor.isAttachedToWindow ||
            !anchor.isShown || !anchor.hasWindowFocus() || !anchor.isEnabled || choices.options.isEmpty()) return false
        val values = choices.options.toList()
        require(values.distinct().size == values.size)
        val labels = values.associateWith(choices.optionLabel)
        val frames = AndroidUiFrameClock(Choreographer.getInstance())
        val scale = object : MotionDurationScale {
            override val scaleFactor get() = readCachedAnimatorDurationScale(anchor.context)
        }
        val icons = object : NativeMenuIcons<MaterialRoundedIcon> {
            override val check = MaterialRoundedIcon.Check
            override fun create(context: Context, icon: MaterialRoundedIcon, color: Int): View =
                ImageView(context).also { bind(it, icon, color) }
            override fun bind(view: View, icon: MaterialRoundedIcon, color: Int) {
                (view as ImageView).setImageDrawable(MaterialRoundedIconDrawable(icon, theme.textDensity.density, color))
            }
        }
        lateinit var opened: Session
        val window = NativePopupMenu(anchor, theme.textDensity, theme.uiAppearance.typography,
            theme.sharedFontResolver, theme.palette, NativeVerticalScrollState(), frames, scope + frames + scale,
            icons, theme.uiAppearance.modals.anchoredPanel,
            onDismissRequest = { if (session === opened) opened.window.expanded(false) },
            onTerminal = { windowTerminal(opened) })
        opened = Session(anchor, window, onTerminal)
        session = opened
        try {
            opened.observe()
            if (!valid(opened)) { retire(opened); return false }
            window.bindChoices(choices.copy(options = values, optionLabel = labels::getValue)) { value ->
                if (session === opened && valid(opened) && !opened.accepting &&
                    opened.accepted == null && !opened.delivered) {
                    opened.accepting = true
                    val admitted = try { window.acceptAction() }
                    catch (failure: Throwable) {
                        try { retire(opened) } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
                        throw failure
                    } finally { opened.accepting = false }
                    if (!admitted || !valid(opened)) {
                        retire(opened)
                    } else {
                        opened.accepted = { onSelected(value) }
                        anchor.postDelayed(opened.abandon, 1500)
                        // The menu relinquishes focus before acceptAction returns,
                        // but Android's actual focus callback may arrive later.
                        scheduleDelivery(opened)
                    }
                }
            }
            window.show()
            return session === opened && window.parent != null
        } catch (failure: Throwable) {
            try { retire(opened) } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    private fun valid(value: Session): Boolean = !closed && !value.retired &&
        session === value && canUse() && value.anchor.isAttachedToWindow &&
        value.anchor.isShown && value.anchor.isEnabled && value.anchor.windowVisibility == View.VISIBLE &&
        value.anchor.rootView === value.root && value.anchor.windowToken === value.token

    private fun scheduleDelivery(value: Session) {
        if (value.accepted == null || value.retired || value.delivered) return
        value.anchor.removeCallbacks(value.delivery)
        value.anchor.post(value.delivery)
    }

    private fun deliver(value: Session) {
        if (value.retired || value.delivered) return
        if (!valid(value)) { retire(value); return }
        if (!value.anchor.hasWindowFocus()) return
        val action = value.accepted ?: return
        value.accepted = null
        value.delivered = true
        value.anchor.removeCallbacks(value.abandon)
        try { action() }
        catch (failure: Throwable) {
            try { retire(value) } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        } finally {
            if (value.terminalObserved) retire(value)
        }
    }

    private fun windowTerminal(value: Session) {
        if (value.retired || value.terminalObserved) return
        value.terminalObserved = true
        try { value.window.close() }
        catch (failure: Throwable) {
            try { retire(value) } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        }
        // Synchronous animator-off terminal can precede acceptAction's result.
        if (value.accepting) return
        if (value.accepted != null) scheduleDelivery(value) else retire(value)
    }

    private fun retire(value: Session) {
        if (value.retired) return
        value.retired = true
        value.accepted = null
        if (session === value) session = null
        var failure: Throwable? = null
        fun cleanup(block: () -> Unit) {
            try { block() } catch (problem: Throwable) {
                val primary = failure
                if (primary == null) failure = problem else if (problem !== primary) primary.addSuppressed(problem)
            }
        }
        cleanup { value.unobserve() }
        cleanup { value.window.close() }
        cleanup { value.terminal() }
        failure?.let { throw it }
    }

    fun dismiss() { session?.let(::retire) }
    override fun close() {
        if (closed) return
        closed = true
        try { dismiss() } finally { scope.cancel() }
    }
}
