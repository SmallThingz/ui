package smallthingz.ui.components

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.font.FontFamily
import smallthingz.ui.text.view.ParagraphView
import smallthingz.ui.unit.Density
import kotlin.math.roundToInt

/** Domain commands, not application layout. The caller owns each drawable and semantic ID. */
data class NativeToolbarMenuAction(val id: String, val label: String, val icon: Drawable, val enabled: Boolean = true)

data class NativeToolbarMenuRow(
    val id: String?,
    val title: String,
    val detail: String? = null,
    val icon: Drawable? = null,
    /** Package/app art is displayed in its original colors; semantic glyphs use the live palette. */
    val applicationIcon: Boolean = false,
    val enabled: Boolean = true,
    /** A URL origin or other explicitly semantic LTR label, never a general locale override. */
    val titleLtr: Boolean = false,
)

/** Optional non-interactive summary uses the same row recipe, not an application-specific view. */
data class NativeToolbarMenuModel(
    val actions: List<NativeToolbarMenuAction> = emptyList(),
    val rows: List<NativeToolbarMenuRow> = emptyList(),
    val heading: String? = null,
    val detail: String? = null,
    val summary: NativeToolbarMenuRow? = null,
) {
    init {
        require(summary?.id == null)
        val ids = actions.map { it.id } + rows.mapNotNull { it.id }
        require(ids.all { it.isNotBlank() } && ids.distinct().size == ids.size)
    }
}

/** Compact arbitrary toolbar menu composition, for the neutral one-lifetime popup host.
 * Existing shared button and settings row recipes own all appearance and accessibility. No app
 * preference/state, page, transport or callback admission is implemented here.
 */
class NativeToolbarMenuContent(
    context: Context,
    private val density: Density,
    private val fontResolver: FontFamily.Resolver,
    private val palette: NativeColorScheme,
    appearance: NativeUiAppearance,
    model: NativeToolbarMenuModel,
    onAction: (String) -> Unit,
) : LinearLayout(context), AutoCloseable {
    private val owned = mutableListOf<AutoCloseable>()
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply {
        isFillViewport = false
        addView(rows, FrameLayout.LayoutParams(-1, -2))
    }
    private val strip: HorizontalScrollView?
    private var callback: ((String) -> Unit)? = onAction
    private fun dp(value: Int) = (value * density.density).roundToInt()
    private fun copyIcon(value: Drawable?): Drawable? = value?.let {
        (it.constantState?.newDrawable(resources) ?: it).mutate()
    }

    init {
        orientation = VERTICAL
        val recipes = appearance.buttons
        val actionRecipe = recipes.neutralText.copy(surface = recipes.raisedIcon.surface)
        val rowRecipe = recipes.neutralText.copy(surface = recipes.neutralText.surface.copy(
            horizontalPaddingDp = NativeCompactDensity.SCREEN_HORIZONTAL_DP,
            verticalPaddingDp = NativeCompactDensity.ROW_VERTICAL_PADDING_DP,
            minimumHeightDp = NativeCompactDensity.MINIMUM_TARGET_DP,
            iconSizeDp = 24, iconGapDp = NativeCompactDensity.ICON_GAP_DP,
            alignContentStart = true))
        strip = model.actions.takeIf { it.isNotEmpty() }?.let { commands ->
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            commands.forEach { item ->
                val button = NativeMaterialButtonView(context, actionRecipe, density, fontResolver) {
                    callback?.invoke(item.id)
                }.apply {
                    contentDescription = item.label
                    tooltipText = item.label
                    setLeadingIcon(copyIcon(item.icon))
                    filterTouchesWhenObscured = true
                    bind("", item.enabled, palette.buttonPalette)
                }
                owned.add(button)
                line.addView(NativeButtonTouchTarget(button), LayoutParams(-2, -2))
            }
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                addView(line, FrameLayout.LayoutParams(-2, -2))
            }
        }
        fun text(value: String, role: NativeTypographyRole, heading: Boolean) {
            rows.addView(ParagraphView(context, appearance.typography[role], density, fontResolver,
                if (heading) palette.ink else palette.muted).apply {
                setText(value)
                isAccessibilityHeading = heading
                setPaddingRelative(dp(NativeCompactDensity.SCREEN_HORIZONTAL_DP),
                    if (heading) dp(NativeCompactDensity.CONTROL_GAP_DP) else 0,
                    dp(NativeCompactDensity.SCREEN_HORIZONTAL_DP),
                    if (heading) 0 else dp(NativeCompactDensity.CONTROL_GAP_DP))
            }, LayoutParams(-1, -2))
        }
        model.heading?.let { text(it, NativeTypographyRole.TITLE_MEDIUM, true) }
        model.detail?.let { text(it, NativeTypographyRole.BODY_SMALL, false) }
        fun addRow(item: NativeToolbarMenuRow) {
            val id = item.id
            if (id != null && item.applicationIcon) {
                val label = item.detail?.let { "${item.title} · $it" } ?: item.title
                val button = NativeMaterialButtonView(context, rowRecipe, density, fontResolver) {
                    callback?.invoke(id)
                }.apply {
                    setLeadingView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(copyIcon(item.icon) ?: context.packageManager.defaultActivityIcon)
                    }, exposeToAccessibility = false)
                    filterTouchesWhenObscured = true
                    bind(label, item.enabled, palette.buttonPalette)
                }
                owned.add(button); rows.addView(button, LayoutParams(-1, -2))
            } else {
                val row = NativeSettingsRow(context, palette.settingsControls, NativeSettingsRowStyle.Compact).apply {
                    filterTouchesWhenObscured = true
                    bind(item.title, item.detail, copyIcon(item.icon), onClick = id?.let { { callback?.invoke(it); Unit } })
                    if (item.titleLtr) titleView.textDirection = View.TEXT_DIRECTION_LTR
                    isEnabled = item.enabled
                }
                owned.add(AutoCloseable { row.bind(item.title, item.detail); row.isEnabled = false })
                rows.addView(row, LayoutParams(-1, -2))
            }
        }
        model.summary?.let(::addRow)
        model.rows.forEach(::addRow)
        if (strip != null) addView(strip, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, -2, if (strip == null) 0f else 1f))
    }

    /** Fixed strip and one accessible row where present; host also adds surface padding. */
    val minimumBodyHeightPx get() = dp(NativeCompactDensity.MINIMUM_TARGET_DP) *
        (if (strip != null && rows.childCount > 0) 2 else 1)

    /** Keep fixed strip adjacent to the actual trigger, without detaching or resetting scroll. */
    fun position(side: NativeToolbarPopupSide) {
        val fixed = strip ?: return
        val last = if (side == NativeToolbarPopupSide.ABOVE) fixed else scroll
        if (getChildAt(childCount - 1) !== last) bringChildToFront(last)
    }

    override fun close() {
        if (callback == null) return
        callback = null
        owned.forEach { it.close() }
        owned.clear()
    }
}
