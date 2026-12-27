package smallthingz.ui.components

/** Both indeterminate progress views admit frames only while presented and visible.
 * Retained clipping or alpha alone is host-owned.
 */
internal fun nativeIndeterminateProgressFramesAdmitted(
    presentationActive: Boolean,
    attached: Boolean,
    shown: Boolean,
    windowVisible: Boolean,
): Boolean = presentationActive && attached && shown && windowVisible
