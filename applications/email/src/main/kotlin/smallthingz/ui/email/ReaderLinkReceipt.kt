package smallthingz.ui.email

/** A passive external-link confirmation belongs to one visible, committed message document. */
data class ReaderLinkReceipt<P : Any, V : Any, D : Any>(
    private val page: P,
    private val view: V,
    private val document: D,
    private val epoch: Long
) {
    fun admits(currentPage: P?, currentView: V?, currentDocument: D?, committedDocument: D?,
               currentEpoch: Long, visible: Boolean): Boolean =
        visible && page === currentPage && view === currentView &&
            document === currentDocument && document === committedDocument && epoch == currentEpoch
}
