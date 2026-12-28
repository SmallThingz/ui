package smallthingz.ui.email

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class MessageScrollAnchorProjectionTest {
    private fun row(id:Int,key:Any,account:Int=-1,subject:String="Visible")=JSONObject().put("id",id).put("key",key)
        .put("accountIndex",account).put("folder",0).put("subject",subject)
    private fun page(vararg rows:JSONObject,user:String="one",folder:String="inbox",number:Int=1)=JSONObject()
        .put("owner",JSONArray().put("fixture.invalid").put(user)).put("folder",0).put("number",number)
        .put("folders",JSONArray().put(JSONObject().put("key",folder))).put("rows",JSONArray(rows.toList()))
    private fun unified(users:List<String>,vararg rows:JSONObject):JSONObject = JSONObject().put("unified",true)
        .put("accountCounts",JSONArray(users.mapIndexed { index,user -> JSONObject().put("index",index).put("folder",0)
            .put("owner",JSONObject().put("host","fixture.invalid").put("user",user))
            .put("folders",JSONArray().put(JSONObject().put("key","INBOX"))) }))
        .put("rows",JSONArray(rows.toList()))
    private fun bind(p:MessageListProjection,page:JSONObject,origin:JSONObject?=null,query:String="")=
        p.update(page,query,listOf("one","two"),linkedSetOf(),refreshOrigin=origin)
    @Test fun exactRefreshReceiptAndVisibleIdentityOnly() {
        val p=MessageListProjection();val old=page(row(0,"keep"),row(1,"other"))
        val next=page(row(0,"new"),row(1,"keep"),row(2,"other"))
        bind(p,old)
        assertNull(p.scrollAnchorAt(0,next,null)); assertNull(p.scrollAnchorAt(0,next,page(row(0,"keep"))))
        assertNull(p.scrollAnchorAt(0,page(row(0,"keep"),user="two"),old))
        assertNull(p.scrollAnchorAt(0,page(row(0,"keep"),folder="other"),old))
        assertNull(p.scrollAnchorAt(0,page(row(0,"keep"),number=2),old))
        val anchor=requireNotNull(p.scrollAnchorAt(0,next,old))
        assertNull(p.resolveScrollAnchor(anchor))
        bind(p,next,old); assertEquals(1,p.resolveScrollAnchor(anchor))
        bind(p,page(row(0,"keep"),user="two"))
        assertNull(p.resolveScrollAnchor(anchor))
    }
    @Test fun unifiedAccountIndexReorderAndDuplicateUidAcrossAccounts() {
        val p=MessageListProjection()
        val old=unified(listOf("one","two"),row(0,"same",0),row(1,"same",1),row(2,"other",0))
        val next=unified(listOf("two","one"),row(0,"same",0),row(1,"other",1),row(2,"same",1))
        bind(p,old)
        val anchor=requireNotNull(p.scrollAnchorAt(0,next,null))
        bind(p,next)
        assertEquals(2,p.resolveScrollAnchor(anchor))
        assertEquals(1,p.items[2].optInt("accountIndex"))
        // A unified-to-account navigation may not reanchor.
        assertNull(p.scrollAnchorAt(2,page(row(0,"same")),null))
    }
    @Test fun missingHiddenAndCoercedDuplicateIdentityNeverReanchor() {
        fun resolved(rows:List<JSONObject>,query:String="",oldRows:List<JSONObject> = listOf(row(0,"keep"))):Int?{
            val p=MessageListProjection();val old=page(*oldRows.toTypedArray());val next=page(*rows.toTypedArray())
            bind(p,old)
            val receipt=requireNotNull(p.scrollAnchorAt(0,next,old))
            bind(p,next,old,query)
            return p.resolveScrollAnchor(receipt)
        }
        assertNull(resolved(listOf(row(0,"new"))))
        assertNull(resolved(listOf(row(0,"keep",subject="Absent")),query="Visible"))
        assertNull(resolved(listOf(row(0,"keep"),row(1,"keep"))))
        assertNull(resolved(listOf(row(0,"keep"),row(1,"other").put("id","0"))))
        assertNull(resolved(listOf(row(0,"keep")),oldRows=listOf(row(0,"keep"),row(1,"keep"))))
        assertNull(resolved(listOf(row(0,"keep")),oldRows=listOf(row(0,"keep"),row(1,"other").put("id","0"))))
        assertEquals(1,resolved(listOf(row(0,"new"),row(1,"keep"))))
    }
    @Test fun unifiedSamePageReprojectionRetainsOnlyExactRowOwner() {
        val p=MessageListProjection();val same=unified(listOf("one"),row(0,"first",0),row(1,"second",0))
        bind(p,same);val anchor=requireNotNull(p.scrollAnchorAt(0,same,null))
        p.update(same,"",listOf("one","two"),linkedSetOf(),orderKey="reverse",order={it.reversed()})
        assertEquals(1,p.resolveScrollAnchor(anchor))
    }
}
