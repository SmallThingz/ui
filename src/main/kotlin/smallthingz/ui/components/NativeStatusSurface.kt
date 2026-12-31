package smallthingz.ui.components

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import smallthingz.ui.common.ControlTheme
import smallthingz.ui.icons.MaterialRoundedIcon
import smallthingz.ui.icons.MaterialRoundedIconDrawable
import kotlin.math.roundToInt

/** Partial operations never replace content that is already available. */
enum class NativeStatusKind { EMPTY, LOADING, PARTIAL, ERROR }

data class NativeStatusPresentation(
    val kind: NativeStatusKind,
    val accessibleLabel: String,
    val icon: MaterialRoundedIcon? = null,
    val title: String = "",
    val detail: String = "",
    val actionText: String? = null,
    val actionEnabled: Boolean = true,
    /** Caller-owned domain glyph resource, when no common material glyph describes the state. */
    @androidx.annotation.DrawableRes val iconResource: Int = 0,
    val titleMaxLines: Int = Int.MAX_VALUE,
    val detailMaxLines: Int = Int.MAX_VALUE,
) {
    init {
        require(accessibleLabel.isNotBlank())
        require(actionText == null || actionText.isNotBlank())
        require(icon == null || iconResource == 0)
        require(titleMaxLines > 0 && detailMaxLines > 0)
    }
}

/**
 * A retained status region, not a modal or a content switcher. Center only when there is no content;
 * use inline for partial results next to the live list/body. The caller owns asynchronous work,
 * cancellation, and request generations; this view publishes the latest action on every bind.
 * Close with the screen's other retained controls.
 */
class NativeStatusSurface(
    context: Context,
    initialTheme: ControlTheme,
    val inline: Boolean = false,
    emphasizedAction: Boolean = !inline,
) : ScrollView(context), AutoCloseable {
    private var theme = initialTheme
    private var last: NativeStatusPresentation? = null
    private var currentAction: (() -> Unit)? = null
    private var closed = false
    private var layoutDensity = -1f
    private var renderedIcon: MaterialRoundedIcon? = null
    private var renderedResource = 0
    private var renderedIconDensity = -1f
    private var renderedIconTint = 0

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }
    private val slot = LinearLayout(context).apply {
        orientation = if (inline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }
    private val glyph = ImageView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = GONE
    }
    private val progress = ProgressBar(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }
    private val text = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = if (inline) Gravity.START else Gravity.CENTER
    }
    private val title = NativeText(context, theme.palette.pageControls,
        NativeTextStyle(if (inline) 14f else 20f, weight = 500)).apply {
        gravity = if (inline) Gravity.START else Gravity.CENTER
        isAccessibilityHeading = !inline
    }
    private val detail = NativeText(context, theme.palette.pageControls,
        NativeTextStyle(14f), NativeTextRole.MUTED).apply {
        gravity = if (inline) Gravity.START else Gravity.CENTER
    }
    private val status = FrameLayout(context).apply {
        addView(glyph, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        addView(progress, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        visibility = GONE
    }
    private val recipe = (if (emphasizedAction) theme.uiAppearance.buttons.tonal
        else theme.uiAppearance.buttons.text).let { it.copy(surface = it.surface.copy(
            minimumHeightDp = maxOf(it.surface.minimumHeightDp, NativeCompactDensity.MINIMUM_TARGET_DP))) }
    private val action = NativeMaterialButtonView(context, recipe,
        theme.textDensity, theme.sharedFontResolver, onClick = ::runAction)
    private val actionTarget = NativeButtonTouchTarget(action).apply { visibility = GONE }

    init {
        isFillViewport = !inline
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        text.addView(title, LinearLayout.LayoutParams(-1, -2))
        text.addView(detail, LinearLayout.LayoutParams(-1, -2))
        // Text receives the unused width only in a compact horizontal feed. Centered
        // layouts instead wrap in both directions and scroll if the screen is very short.
        slot.addView(status, LinearLayout.LayoutParams(-2, -2))
        slot.addView(text, if (inline) LinearLayout.LayoutParams(0, -2, 1f)
            else LinearLayout.LayoutParams(-1, -2))
        content.addView(slot, LinearLayout.LayoutParams(-1, -2))
        content.addView(actionTarget, LinearLayout.LayoutParams(-2, -2))
        addView(content, FrameLayout.LayoutParams(-1, -2))
        refreshSpacing()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun refreshSpacing() {
        val density = resources.displayMetrics.density
        if (layoutDensity == density) return
        layoutDensity = density
        val inset = dp(if (inline) NativeCompactDensity.SCREEN_HORIZONTAL_DP else NativeCompactDensity.EMPTY_INSET_DP)
        val vertical = dp(if (inline) NativeCompactDensity.ROW_VERTICAL_PADDING_DP else NativeCompactDensity.EMPTY_INSET_DP)
        content.setPaddingRelative(inset, vertical, inset, vertical)
        val size = dp(if (inline) 20 else NativeCompactDensity.EMPTY_GLYPH_DP)
        status.layoutParams = (status.layoutParams as LinearLayout.LayoutParams).apply {
            width = size; height = size
            marginEnd = if (inline) dp(NativeCompactDensity.ICON_GAP_DP) else 0
            bottomMargin = if (inline) 0 else dp(NativeCompactDensity.SECTION_GAP_DP)
        }
        detail.layoutParams = (detail.layoutParams as LinearLayout.LayoutParams).apply {
            topMargin = dp(if (inline) 2 else NativeCompactDensity.CONTROL_GAP_DP)
        }
        actionTarget.layoutParams = (actionTarget.layoutParams as LinearLayout.LayoutParams).apply {
            topMargin = dp(NativeCompactDensity.SECTION_GAP_DP)
        }
    }

    private fun runAction() {
        if (!closed && isShown && actionTarget.isShown &&
            last?.actionEnabled == true && last?.actionText != null)
            currentAction?.invoke()
    }

    fun bind(presentation: NativeStatusPresentation, newTheme: ControlTheme = theme,
             onAction: (() -> Unit)? = null) {
        check(!closed)
        require(inline || presentation.kind != NativeStatusKind.PARTIAL) {
            "Partial status belongs alongside ready content, not on a replacement screen."
        }
        require(presentation.actionText == null || !presentation.actionEnabled || onAction != null)
        refreshSpacing()
        val old = last
        val paletteChanged = theme.palette != newTheme.palette
        val typographyChanged = theme.textDensity !== newTheme.textDensity ||
            theme.sharedFontResolver !== newTheme.sharedFontResolver
        theme = newTheme
        currentAction = onAction
        // Even an identical visual state receives the latest owner callback.
        last = presentation
        if (paletteChanged) {
            title.applyPalette(theme.palette.pageControls)
            detail.applyPalette(theme.palette.pageControls)
        }
        if (typographyChanged) action.bindTypography(theme.textDensity, theme.sharedFontResolver)
        val tint = if (presentation.kind == NativeStatusKind.ERROR) theme.palette.error else theme.palette.onSurfaceVariant
        if (presentation.icon != renderedIcon || presentation.iconResource != renderedResource ||
            renderedIconDensity != layoutDensity || renderedIconTint != tint) {
            renderedIcon = presentation.icon; renderedResource = presentation.iconResource
            renderedIconDensity = layoutDensity; renderedIconTint = tint
            val drawable = presentation.icon?.let { MaterialRoundedIconDrawable(it, layoutDensity, tint) }
                ?: presentation.iconResource.takeUnless { it == 0 }?.let { context.getDrawable(it)?.mutate() }
            if (presentation.iconResource != 0) drawable?.setTint(tint)
            glyph.setImageDrawable(drawable)
        }
        if (old == presentation && !paletteChanged && !typographyChanged) return
        val pending = presentation.kind == NativeStatusKind.LOADING || presentation.kind == NativeStatusKind.PARTIAL
        // A spinner or a mark, never both competing for the same semantic space.
        progress.visibility = if (pending) VISIBLE else GONE
        if (old == null || paletteChanged)
            progress.indeterminateTintList = ColorStateList.valueOf(theme.palette.primary)
        val hasGlyph = presentation.icon != null || presentation.iconResource != 0
        glyph.visibility = if (!pending && hasGlyph) VISIBLE else GONE
        status.visibility = if (pending || hasGlyph) VISIBLE else GONE
        // Metadata may coexist with an independently meaningful pending indicator.
        // Only expose a second status node when activity or icon-only state has no visible label.
        val hasTitle = presentation.title.isNotBlank()
        val hasDetail = presentation.detail.isNotBlank()
        val announceMark = pending || !hasTitle && !hasDetail
        status.contentDescription = if (announceMark) presentation.accessibleLabel else null
        status.importantForAccessibility = if (announceMark && status.visibility == VISIBLE)
            IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
        status.accessibilityLiveRegion = if (announceMark) ACCESSIBILITY_LIVE_REGION_POLITE
            else ACCESSIBILITY_LIVE_REGION_NONE
        title.visibility = if (hasTitle) VISIBLE else GONE
        detail.visibility = if (hasDetail) VISIBLE else GONE
        if (old?.title != presentation.title) title.text = presentation.title
        if (old?.detail != presentation.detail) detail.text = presentation.detail
        if (old?.titleMaxLines != presentation.titleMaxLines) {
            title.maxLines = presentation.titleMaxLines
            title.ellipsize = if (presentation.titleMaxLines == Int.MAX_VALUE) null else android.text.TextUtils.TruncateAt.END
        }
        if (old?.detailMaxLines != presentation.detailMaxLines) {
            detail.maxLines = presentation.detailMaxLines
            detail.ellipsize = if (presentation.detailMaxLines == Int.MAX_VALUE) null else android.text.TextUtils.TruncateAt.END
        }
        title.accessibilityLiveRegion = if (hasTitle) ACCESSIBILITY_LIVE_REGION_POLITE else ACCESSIBILITY_LIVE_REGION_NONE
        detail.accessibilityLiveRegion = if (!hasTitle && hasDetail) ACCESSIBILITY_LIVE_REGION_POLITE else ACCESSIBILITY_LIVE_REGION_NONE
        text.visibility = if (hasTitle || hasDetail) VISIBLE else GONE
        // A message with no visible glyph or words still needs an accessible status node.
        importantForAccessibility = if (!hasTitle && !hasDetail && status.visibility != VISIBLE)
            IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
        contentDescription = if (importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES)
            presentation.accessibleLabel else null
        if (old?.kind != presentation.kind) detail.setTextIsSelectable(presentation.kind == NativeStatusKind.ERROR)
        actionTarget.visibility = if (presentation.actionText == null) GONE else VISIBLE
        if (old?.actionText != presentation.actionText || old?.actionEnabled != presentation.actionEnabled ||
            paletteChanged || typographyChanged) presentation.actionText?.let {
            action.bind(it, presentation.actionEnabled, theme.palette.buttonPalette)
            if (action.contentDescription != it) action.contentDescription = it
        }
    }

    /** Retheme the same retained presentation and owner callback. No app-side mirror is needed. */
    fun rebindTheme(newTheme: ControlTheme) {
        check(!closed)
        val state = last
        if (state != null) bind(state, newTheme, currentAction)
        else {
            // Before first binding, retain the original widget setup only until
            // this window's next actual presentation.
            theme = newTheme
            title.applyPalette(theme.palette.pageControls)
            detail.applyPalette(theme.palette.pageControls)
            action.bindTypography(theme.textDensity, theme.sharedFontResolver)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (closed) return
        refreshSpacing()
        last?.let { bind(it, theme, currentAction) }
    }

    override fun close() {
        if (closed) return
        currentAction = null
        closed = true
        progress.visibility = GONE
        actionTarget.visibility = GONE
        action.close()
    }
}
