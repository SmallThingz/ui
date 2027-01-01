package smallthingz.ui.email

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReaderRecipientSummaryTest {
    private val roles=linkedMapOf("from" to "From", "to" to "To", "cc" to "Cc", "bcc" to "Bcc", "replyTo" to "Reply-To")
    private fun JSONObject.label(key:String)=if(isNull(key))"" else optString(key)
    private fun JSONObject.people(role:String)=optJSONObject("headers")?.optJSONArray(role)?.let { a -> List(a.length()){a.getJSONObject(it)} }.orEmpty()

    // Previous exact reader projection as an independent semantic oracle.
    private fun JSONObject.previousSummary(account: String): String {
        var first = ""
        var count = 0
        var mine = ""
        for (role in listOf("to", "cc", "bcc")) for (person in people(role)) {
            val address = person.label("address")
            if (first.isEmpty()) first = roles.getValue(role) + " " + person.label("name").ifBlank { address }
            if (mine.isEmpty() && account.isNotBlank() && account.equals(address, true)) mine = roles.getValue(role) + " me"
            count++
        }
        if (count == 0) return "Details"
        return mine.ifEmpty { first } + if (count > 1) " +${count - 1}" else ""
    }

    private fun fixture(n:Int,mine:Int):JSONObject {
        val headers=JSONObject();val names=arrayOf("to","cc","bcc");val arrays=names.map{JSONArray()}
        repeat(n){i-> arrays[i*3/n.coerceAtLeast(1)].put(JSONObject()
            .put("address",if(i==mine)"ME@example.invalid" else "r$i@example.invalid")
            .put("name",if(i%4==0)"" else "Synthetic $i"))}
        names.forEachIndexed{i,name->headers.put(name,arrays[i])}
        return JSONObject().put("headers",headers)
    }

    @Test fun exactSmallAndNativeRecipientLimitMatchesPreviousSummary() {
        for(n in listOf(0,1,2,8,64,512,2000)) for(mine in listOf(-1,0,n-1).distinct()) {
            val page=fixture(n,mine)
            for(account in listOf("me@example.invalid","","  ","other@example.invalid"))
                assertEquals(page.previousSummary(account),readerRecipientSummary(page,account))
        }
        val page=fixture(2000,0)
        assertEquals("To me +1999",readerRecipientSummary(page,"me@example.invalid"))
        assertEquals("Details",readerRecipientSummary(JSONObject(),"me@example.invalid"))
    }

    @Test fun mutableMetadataAndMalformedLaterRecipientRetainExactBehavior() {
        val page=fixture(1,-1)
        page.getJSONObject("headers").getJSONArray("to").getJSONObject(0).put("address","ME@example.invalid")
        assertEquals("To me",readerRecipientSummary(page,"me@example.invalid"))
        val invalid=fixture(4,0)
        invalid.getJSONObject("headers").getJSONArray("bcc").put(JSONObject.NULL)
        assertThrows(Exception::class.java){invalid.previousSummary("me@example.invalid")}
        assertThrows(Exception::class.java){readerRecipientSummary(invalid,"me@example.invalid")}
        val odd=JSONObject().put("headers",JSONObject().put("to",JSONArray().put(JSONObject())))
        assertEquals(odd.previousSummary(""),readerRecipientSummary(odd,""))
    }
}
