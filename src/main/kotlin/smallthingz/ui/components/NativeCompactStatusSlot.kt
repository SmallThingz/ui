package smallthingz.ui.components

import android.content.Context
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import kotlinx.coroutines.CoroutineScope
import smallthingz.ui.controls.ControlPalette
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import smallthingz.ui.icons.NativeGlyphView
import smallthingz.ui.runtime.MonotonicFrameClock

/**
 * A noninteractive, compact operation slot. Existing progress views own their
 * motion and palette; this view only selects presentation and accessibility.
 *
 * For a merged clickable row, use standaloneAccessibility=false and expose
 * status.semanticSummary() and the host-owned action at the row instead.
 */
class NativeCompactStatusSlot(
    context: Context,
    initialScheme: NativeColorScheme,
    private val frames: MonotonicFrameClock,
    private val scope: CoroutineScope,
    private val durationScale: () -> Float,
    private val standaloneAccessibility: Boolean = true,
    private val reserveSpaceWhenIdle: Boolean = false,
    textPalette: ControlPalette = initialScheme.pageControls,
    textStyle: NativeTextStyle = NativeTextStyle(14f),
) : LinearLayout(context) {
    private var status: NativeOperationStatus = NativeOperationStatus.Idle
    private var presented = true
    private var boundScheme = initialScheme
    private var boundTextPalette = textPalette
    private val indicator = FrameLayout(context)
    private val detail = NativeText(context, textPalette, textStyle, NativeTextRole.MUTED)
    private var spinner: NativeCircularProgress? = null
    private var bar: NativeDeterminateLinearProgress? = null
    private var glyph: NativeGlyphView<MaterialRoundedIcon>? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = false
        isFocusable = false
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        indicator.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        detail.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(indicator, LayoutParams(0, 0))
        addView(detail, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        applyGeometry()
        detail.visibility = GONE
        updatePresentation()
    }

    /** Center the existing noninteractive status in its caller-owned content frame. */
    fun attachCentered(host: FrameLayout) {
        if (parent === host) return
        check(parent == null) { "Status slot already belongs to another host" }
        host.addView(this, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun bind(
        next: NativeOperationStatus,
        scheme: NativeColorScheme,
        textPalette: ControlPalette = scheme.pageControls,
    ) {
        val previous = status
        val appearanceChanged = boundScheme != scheme || boundTextPalette != textPalette
        if (previous == next && !appearanceChanged) return
        status = next
        boundScheme = scheme
        boundTextPalette = textPalette
        // Common byte-progress refresh: no text/layout/icon rebinding.
        if (!appearanceChanged && previous is NativeOperationStatus.Busy && next is NativeOperationStatus.Busy &&
            previous.operationId == next.operationId && previous.label == next.label &&
            previous.visibleDetail == next.visibleDetail && previous.progress != null && next.progress != null &&
            bar != null) {
            bar?.bind(next.progress, scheme.primary, scheme.surfaceVariant,
                resources.displayMetrics.density, next.operationId, terminal = false)
            return
        }
        detail.applyPalette(textPalette)
        val visibleDetail = next.visibleDetail?.takeUnless { it.isBlank() }.orEmpty()
        if (detail.text.toString() != visibleDetail) detail.text = visibleDetail
        detail.visibility = if (visibleDetail.isEmpty()) GONE else VISIBLE
        detail.setTextColor(if (next is NativeOperationStatus.Failed) scheme.error else textPalette.muted)

        val visual = when (next) {
            NativeOperationStatus.Idle, is NativeOperationStatus.Message -> null
            is NativeOperationStatus.Busy -> if (next.progress == null) {
                val view = spinner ?: NativeCircularProgress(context, scheme.primary, frames, scope, durationScale)
                    .also {
                        // This slot owns presentation admission. Do not start
                        // an indicator until the selected state is visible.
                        it.setPresentationActive(false)
                        spinner = it
                        addIndicator(it, 20f, 20f)
                    }
                view.bindSurfacePreset(scheme.surfacePreset)
                view.setColor(scheme.primary)
                view
            } else {
                val view = bar ?: NativeDeterminateLinearProgress(context, scheme.primary,
                    scheme.surfaceVariant, resources.displayMetrics.density)
                    .also { bar = it; addIndicator(it, 32f, 4f) }
                view.bindSurfacePreset(scheme.surfacePreset)
                view.bind(next.progress, scheme.primary, scheme.surfaceVariant,
                    resources.displayMetrics.density, next.operationId, terminal = false)
                view
            }
            is NativeOperationStatus.Paused -> showGlyph(MaterialRoundedIcon.Pause, scheme.onSurfaceVariant)
            is NativeOperationStatus.Failed -> showGlyph(MaterialRoundedIcon.Warning, scheme.error)
        }
        // Keep the currently selected renderer visible across repeated binds;
        // only a state transition changes child participation or animation.
        for (child in listOfNotNull(spinner, bar, glyph)) {
            val nextVisibility = if (child === visual) VISIBLE else INVISIBLE
            if (child.visibility != nextVisibility) child.visibility = nextVisibility
        }
        indicator.visibility = if (next is NativeOperationStatus.Message) GONE else VISIBLE
        val params = detail.layoutParams as LayoutParams
        val gap = if (next is NativeOperationStatus.Message) 0 else context.componentDp(6f)
        if (params.marginStart != gap) {
            params.marginStart = gap
            detail.layoutParams = params
        }
        updatePresentation()
        // Do not announce every progress tick. The authoritative fraction is
        // returned by the accessibility node on demand.
        if (standaloneAccessibility && presented &&
            (previous::class != next::class || previous.semanticSummary() != next.semanticSummary() ||
                ((previous as? NativeOperationStatus.Busy)?.progress == null) !=
                ((next as? NativeOperationStatus.Busy)?.progress == null))) {
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }
    }

    /** A retained page can be offscreen without being detached. Never animate it. */
    fun setPresentationActive(active: Boolean) {
        if (presented == active) return
        presented = active
        updatePresentation()
    }

    fun motionScaleChanged() { spinner?.motionScaleChanged() }

    private fun showGlyph(icon: MaterialRoundedIcon, tint: Int): View {
        val view = glyph ?: NativeGlyphView(context, icon, tint, ::MaterialRoundedIconDrawable)
            .also { glyph = it; addIndicator(it, 20f, 20f) }
        view.bindGlyph(icon, tint)
        return view
    }

    private fun addIndicator(view: View, width: Float, height: Float) {
        view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        indicator.addView(view, FrameLayout.LayoutParams(context.componentDp(width),
            context.componentDp(height), Gravity.CENTER))
    }

    private fun updatePresentation() {
        val active = presented && status != NativeOperationStatus.Idle &&
            (!isAttachedToWindow || windowVisibility == VISIBLE)
        visibility = if (active) VISIBLE else if (status == NativeOperationStatus.Idle && !reserveSpaceWhenIdle) GONE
            else INVISIBLE
        importantForAccessibility = if (active && standaloneAccessibility) IMPORTANT_FOR_ACCESSIBILITY_YES
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        spinner?.setPresentationActive(active && spinner?.visibility == VISIBLE)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!standaloneAccessibility || !presented || status == NativeOperationStatus.Idle) return
        info.contentDescription = status.semanticSummary()
        info.text = null
        val busy = status as? NativeOperationStatus.Busy
        if (busy != null) {
            info.className = "android.widget.ProgressBar"
            info.rangeInfo = busy.progress?.let {
                AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0f, 1f, it)
            }
            AccessibilityNodeInfoCompat.wrap(info).stateDescription = busy.progress?.let {
                context.getString(smallthingz.ui.R.string.template_percent, calibrationProgressPercent(it))
            } ?: context.getString(smallthingz.ui.R.string.in_progress)
        }
    }

    // One semantic owner: progress and decorative glyph children never
    // announce duplicate state, even when the native progress view ticks.
    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent) = false

    private fun applyGeometry() {
        indicator.layoutParams = LayoutParams(context.componentDp(32f), context.componentDp(32f))
        detail.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            .apply { marginStart = if (status is NativeOperationStatus.Message) 0 else context.componentDp(6f) }
        fun resize(view: View?, width: Float, height: Float) {
            view?.layoutParams = FrameLayout.LayoutParams(context.componentDp(width),
                context.componentDp(height), Gravity.CENTER)
        }
        resize(spinner, 20f, 20f); resize(bar, 32f, 4f); resize(glyph, 20f, 20f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updatePresentation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updatePresentation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyGeometry()
        bar?.refreshDisplayDensity(resources.displayMetrics.density)
    }
}
