package smallthingz.ui.control

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import smallthingz.ui.components.NativeButtonTouchTarget
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeMaterialButtonView
import smallthingz.ui.dsl.UndoNoticeView
import smallthingz.ui.components.NativeUiAppearance
import smallthingz.ui.dsl.SettingsSection
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

enum class AddressEdge { Top, Bottom }
data class ChromeAction(val id: String, val label: String, val enabled: Boolean = true)
data class UndoNotice(val id: Long, val message: String, val undoLabel: String)

interface ControlHost {
    fun editAddress()
    fun action(id: String)
    fun undo(id: Long)
    fun dismiss(id: Long)
    fun download(id: Long)
}

/** Supply an inset-safe viewport. The host owns content, notice expiry and accepted state. */
class ControlChrome(
    context: Context,
    private val colors: NativeColorScheme,
    host: ControlHost,
    content: View,
) : LinearLayout(context), AutoCloseable {
    private var owner: ControlHost? = host
    private val density = Density(context)
    private val fonts = createFontFamilyResolver(context)
    private val address = SettingsSection(context, colors)
    private val location = address.row("").apply {
        titleView.maxLines = 1
        titleView.ellipsize = TextUtils.TruncateAt.END
    }
    private val actions = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private val strip = HorizontalScrollView(context).apply {
        visibility = GONE
        isFillViewport = true
        addView(actions, -2, -2)
    }
    private val navigation = object : LinearLayout(context) {
        // Reserve room for the scrolling strip even with long translated menu labels.
        override fun measureChildWithMargins(
            child: View, parentWidth: Int, widthUsed: Int, parentHeight: Int, heightUsed: Int,
        ) {
            val limit = if (child !== strip && strip.visibility == VISIBLE &&
                MeasureSpec.getMode(parentWidth) != MeasureSpec.UNSPECIFIED) {
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(parentWidth) / 2, MeasureSpec.AT_MOST)
            } else parentWidth
            super.measureChildWithMargins(child, limit, widthUsed, parentHeight, heightUsed)
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        addView(strip, LayoutParams(0, -2, 1f))
        visibility = GONE
    }
    private var pinned: NativeButtonTouchTarget? = null
    private var pinnedId: String? = null
    private val bar = LinearLayout(context).apply {
        orientation = VERTICAL
        setBackgroundColor(colors.surface)
        addView(address.view, -1, -2)
        addView(navigation, -1, -2)
    }
    private val viewport = FrameLayout(context)
    private val swipe = UndoNoticeView(context, colors)
    private val targets = mutableMapOf<String, NativeButtonTouchTarget>()
    private var previous = emptyList<ChromeAction>()

    init {
        orientation = VERTICAL
        addView(bar, -1, -2)
        viewport.addView(content, -1, -1)
        viewport.addView(swipe, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        viewport.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (l != oldL || t != oldT || r != oldR || b != oldB) swipe.cancelPendingInputEvents()
        }
        addView(viewport, LayoutParams(-1, 0, 1f))
    }

    fun bind(edge: AddressEdge, addressLabel: String, commands: List<ChromeAction>, notice: UndoNotice? = null) =
        bind(edge, addressLabel, commands, notice, overflow = null)

    /** Keeps [overflow] at the trailing edge while navigation commands scroll independently. */
    fun bind(
        edge: AddressEdge,
        addressLabel: String,
        commands: List<ChromeAction>,
        notice: UndoNotice? = null,
        overflow: ChromeAction?,
    ) {
        val host = checkNotNull(owner)
        require(commands.distinctBy { it.id }.size == commands.size)
        require(overflow == null || commands.none { it.id == overflow.id })
        val top = edge == AddressEdge.Top
        if ((getChildAt(0) === bar) != top) {
            val focused = bar.findFocus()
            removeView(bar)
            bar.removeView(address.view)
            bar.addView(address.view, if (top) 0 else 1)
            addView(bar, if (top) 0 else 1)
            focused?.requestFocus()
        }
        location.bind(addressLabel, onClick = host::editAddress)
        bindActions(commands)
        bindOverflow(overflow)
        navigation.visibility = if (commands.isEmpty() && overflow == null) GONE else VISIBLE
        if (notice == null) {
            swipe.clear()
        } else {
            swipe.show(notice.id, notice.message, notice.undoLabel,
                { host.dismiss(notice.id) }, { host.undo(notice.id) })
        }
    }

    /** Resolve afresh when opening a NativePopupMenu, including after host recreation. */
    fun overflowAnchor(id: String): View? = pinned?.takeIf {
        owner != null && pinnedId == id && it.button.isEnabled && it.isAttachedToWindow &&
            it.isShown && it.isLaidOut && it.width > 0 && it.height > 0
    }

    private fun newTarget(id: String): NativeButtonTouchTarget {
        val button = NativeMaterialButtonView(context, NativeUiAppearance.Default.buttons.text,
            density, fonts) { owner?.action(id) }
        button.filterTouchesWhenObscured = true
        return NativeButtonTouchTarget(button)
    }

    private fun bindOverflow(command: ChromeAction?) {
        if (pinnedId != command?.id) {
            pinned?.let {
                it.button.close()
                navigation.removeView(it)
            }
            pinnedId = command?.id
            pinned = command?.let { newTarget(it.id) }
            pinned?.let { navigation.addView(it, LayoutParams(-2, -2)) }
        }
        if (command != null) pinned?.button?.bind(command.label, command.enabled, colors.buttonPalette)
    }

    private fun bindActions(commands: List<ChromeAction>) {
        if (commands == previous) return
        val ids = commands.mapTo(mutableSetOf()) { it.id }
        targets.entries.removeAll { (id, target) ->
            if (id in ids) false else {
                target.button.close()
                actions.removeView(target)
                true
            }
        }
        commands.forEachIndexed { index, command ->
            val id = command.id
            val target = targets.getOrPut(id) {
                newTarget(id).also { actions.addView(it, index, LayoutParams(-2, -2)) }
            }
            target.button.bind(command.label, command.enabled, colors.buttonPalette)
        }
        if (commands.indices.any { actions.getChildAt(it) !== targets[commands[it].id] }) {
            commands.forEach { actions.bringChildToFront(targets.getValue(it.id)) }
        }
        strip.visibility = if (commands.isEmpty()) GONE else VISIBLE
        previous = commands.toList()
    }

    override fun close() {
        if (owner == null) return
        owner = null
        swipe.clear()
        location.bind("")
        targets.values.forEach { it.button.close() }
        bindOverflow(null)
        targets.clear()
        actions.removeAllViews()
        viewport.removeAllViews()
    }
}
