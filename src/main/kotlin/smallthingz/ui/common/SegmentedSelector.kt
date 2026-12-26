package smallthingz.ui.common

import android.content.Context
import android.view.View
import smallthingz.ui.components.NativeChoice
import smallthingz.ui.components.NativeLabeledSegmentedLayout
import smallthingz.ui.components.NativeSegmentedControl

/** Retained single-selection capsule. Owners bind the authoritative selection through [bind]. */
class SegmentedSelector<T : Any> internal constructor(
    private val capsule: NativeSegmentedControl,
    options: List<SegmentOption<T>>,
    selected: T,
    theme: ControlTheme,
    onSelectionRequest: (T) -> Boolean,
) : AutoCloseable {
    constructor(context: Context, theme: ControlTheme, options: List<SegmentOption<T>>, selected: T,
        inputAllowed: () -> Boolean = { true }, onSelectionRequest: (T) -> Boolean,
    ) : this(NativeSegmentedControl(context, theme.colors.settingsControls,
        theme.appearance.settingsSelectors.segmented, theme.density.density, inputAllowed),
        options, selected, theme, onSelectionRequest)

    val view: View get() = capsule
    private var bindings: SegmentBindings<T, NativeChoice>? = SegmentBindings { id, option ->
        val description = option.disabledReason?.takeIf { !option.enabled }?.let { "${option.label}. $it" }
        NativeChoice(id, option.label, enabled = option.enabled, contentDescription = description)
    }

    init {
        capsule.onSelectionRequest = { id -> bindings?.value(id)?.let(onSelectionRequest) == true }
        bind(options, selected, theme)
    }

    fun bind(options: List<SegmentOption<T>>, selected: T, theme: ControlTheme) {
        val current = bindings ?: return
        val id = current.bind(options, selected)
        capsule.bind(current.rows, id, theme.colors.settingsControls, theme.density.density)
    }

    /** Publish an accepted value and palette using the last bound options. */
    fun bindSelection(selected: T, theme: ControlTheme) {
        val current = bindings ?: return
        capsule.bind(current.rows, current.selectionId(selected), theme.colors.settingsControls, theme.density.density)
    }

    fun layoutWithTitle(title: View) = NativeLabeledSegmentedLayout(title, capsule)

    override fun close() {
        if (bindings == null) return
        bindings = null
        capsule.close()
    }
}
