package smallthingz.ui.email

/** Account labels can be searched locally but must not enter recent searches. */
class MailSettingResult(
    val title: String,
    val detail: String? = null,
    private val account: Boolean = false,
    val open: () -> Unit,
) {
    private val searchable = listOfNotNull(
        title, detail, if (account) "Account settings server" else null
    ).joinToString(" ")

    fun matches(query: String): Boolean =
        query.trim().split(whitespace).all { searchable.contains(it, ignoreCase = true) }

    fun activate(query: String, remember: (String) -> Unit) {
        if (!account && query.isNotBlank()) remember(query)
        open()
    }

    private companion object {
        val whitespace = Regex("""\s+""")
    }
}
