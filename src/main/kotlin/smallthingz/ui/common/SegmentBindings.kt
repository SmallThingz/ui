package smallthingz.ui.common

/** Stable identity and display text for a segment. [disabledReason] is announced only while disabled. */
data class SegmentOption<T : Any>(
    val value: T,
    val label: String,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
)

/** Disable a whole setting without repeating a separately displayed explanation on each segment.
 * Always pass the original list when re-enabling the setting. */
fun <T : Any> List<SegmentOption<T>>.withSelectorEnabled(
    enabled: Boolean, displayedReason: String? = null,
): List<SegmentOption<T>> {
    if (enabled) return this
    val shared = displayedReason?.trim()
    return map { option ->
        val reason = option.disabledReason?.takeIf {
            !option.enabled && it.isNotBlank() && it.trim() != shared
        }
        option.copy(enabled = false, disabledReason = reason)
    }
}

/** Stable view IDs and rendered options. The owner retains the accepted value. */
internal class SegmentBindings<T : Any, R>(private val render: (String, SegmentOption<T>) -> R) {
    private var snapshot = emptyList<SegmentOption<T>>()
    private var ids = emptyMap<T, String>()
    private var values = emptyMap<String, T>()
    private var counter = 0L
    var rows = emptyList<R>()
        private set

    fun value(id: String): T? = values[id]

    fun selectionId(selected: T): String =
        requireNotNull(ids[selected]) { "Selected value must be an option" }

    fun bind(options: List<SegmentOption<T>>, selected: T): String {
        if (snapshot == options) return selectionId(selected)
        val next = options.toList()
        var serial = counter
        val keys = next.associate { it.value to (ids[it.value] ?: (++serial).toString()) }
        require(keys.size == next.size) { "Segment values must be unique" }
        val selectedId = requireNotNull(keys[selected]) { "Selected value must be an option" }
        val rendered = next.map { render(keys.getValue(it.value), it) }
        values = keys.entries.associate { (value, id) -> id to value }
        rows = rendered
        snapshot = next
        ids = keys
        counter = serial
        return selectedId
    }
}
