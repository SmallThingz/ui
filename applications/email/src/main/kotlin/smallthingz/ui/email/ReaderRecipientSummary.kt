package smallthingz.ui.email

import org.json.JSONObject

private fun JSONObject.label(key: String) = if (isNull(key)) "" else optString(key)
private val roles = linkedMapOf("from" to "From", "to" to "To", "cc" to "Cc", "bcc" to "Bcc", "replyTo" to "Reply-To")
private val summaryRoles = arrayOf("to", "cc", "bcc")

/** Repeated reader header projection without allocating recipient lists.
 * Validate every original object even after the displayed owner is found. */
fun readerRecipientSummary(page: JSONObject, account: String): String {
    val headers=page.optJSONObject("headers") ?: return "Details"
    var first=""
    var mine=""
    var count=0
    val matchAccount=account.isNotBlank()
    for(role in summaryRoles) {
        val entries=headers.optJSONArray(role) ?: continue
        val end=entries.length()
        count+=end
        var i=0
        if(first.isEmpty() && i<end) {
            val person=entries.getJSONObject(i++)
            val address=person.label("address")
            first=roles.getValue(role)+" "+person.label("name").ifBlank{address}
            if(matchAccount && account.equals(address,true)) mine=roles.getValue(role)+" me"
        }
        if(mine.isEmpty() && matchAccount) {
            while(i<end) {
                val address=entries.getJSONObject(i++).label("address")
                if(account.equals(address,true)) { mine=roles.getValue(role)+" me";break }
            }
        }
        // Validate all remaining original elements, without materializing a
        // list or reading unused fields after the first matching recipient.
        while(i<end) entries.getJSONObject(i++)
    }
    if(count==0)return "Details"
    return mine.ifEmpty{first}+if(count>1)" +${count-1}" else ""
}
