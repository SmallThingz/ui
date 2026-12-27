package smallthingz.ui.components

/**
 * Presentation only. The host owns operation identity, cancellation, errors and
 * completion. Routine state is described semantically, not printed as a label.
 */
sealed interface NativeOperationStatus {
    val label: String?
    val visibleDetail: String?

    data object Idle : NativeOperationStatus {
        override val label: String? = null
        override val visibleDetail: String? = null
    }

    data class Busy(
        val operationId: Long,
        override val label: String,
        // Null represents genuinely indeterminate work, never a made-up 0%.
        val progress: Float? = null,
        override val visibleDetail: String? = null,
    ) : NativeOperationStatus {
        init {
            require(label.isNotBlank())
            require(progress == null || progress.isFinite() && progress in 0f..1f)
        }
    }

    data class Paused(
        override val label: String,
        override val visibleDetail: String? = null,
    ) : NativeOperationStatus {
        init { require(label.isNotBlank()) }
    }

    /** Empty/informational content remains readable without a warning icon. */
    data class Message(override val visibleDetail: String) : NativeOperationStatus {
        init { require(visibleDetail.isNotBlank()) }
        override val label: String = visibleDetail
    }

    // An actionable failure must remain visible, not become an unlabeled icon.
    data class Failed(override val label: String, override val visibleDetail: String) : NativeOperationStatus {
        init { require(label.isNotBlank() && visibleDetail.isNotBlank()) }
    }

    /** Use this when a containing clickable row owns accessibility admission. */
    fun semanticSummary(): String = listOfNotNull(label, visibleDetail?.takeUnless { it.isBlank() })
        .distinct().joinToString(", ")
}
