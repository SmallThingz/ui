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
class DraftMirrorProjectionTest {
    // Exact display-route semantics from current consumer. Production passes
    // its real owner/folder resolver, not these synthetic fixture callbacks.
    private fun key(value: Any?) = (value as? String)?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
    private fun owner(record: JSONObject?): Pair<String, String>? {
        val host=key(record?.opt("host")) ?: return null
        val user=key(record?.opt("user")) ?: return null
        val result=host.trim().map { if(it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("") to user.trim()
        return result.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }
    }
    private fun folder(value: JSONObject): String? {
        val entries=value.optJSONArray("folders") ?: return null
        val keys=List(entries.length()){i->key(entries.optJSONObject(i)?.opt("key")) ?: return null}
        if(keys.distinct().size!=keys.size)return null
        val i=when(val n=value.opt("folder")){
            is Int -> n.takeIf { it>=0 }
            is Long -> n.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
            else->null
        } ?: return null
        return keys.getOrNull(i)
    }
    private inner class Draft(override val owner: Pair<String,String>, val item:JSONObject):DraftMirrorEntry {
        override val providerKey get()=item.optString("providerKey")
        override val providerFolder get()=item.optString("providerFolder")
        override fun mirrors(page:JSONObject,row:JSONObject):Boolean {
            val key=providerKey;val folder=providerFolder
            if(key.isEmpty()||folder.isEmpty()||key!=row.opt("key"))return false
            if(!page.optBoolean("unified"))return owner==this@DraftMirrorProjectionTest.owner(page.optJSONObject("draftOwner"))&&folder==this@DraftMirrorProjectionTest.folder(page)
            val source=page.optJSONArray("accountCounts")?.let { a -> List(a.length()){a.getJSONObject(it)} }
                ?.singleOrNull{it.opt("index")==row.opt("accountIndex")} ?:return false
            return owner==this@DraftMirrorProjectionTest.owner(source.optJSONObject("owner"))&&source.opt("folder")==row.opt("folder")&&folder==this@DraftMirrorProjectionTest.folder(source)
        }
    }
    private data class Fixture(val page:JSONObject,val rows:List<JSONObject>,val drafts:List<DraftMirrorEntry>)
    private fun fixture(accounts:Int,count:Int,sparse:Boolean):Fixture {
        val page=JSONObject().put("unified",accounts>1).put("folder",1);val sources=JSONArray()
        val rows=mutableListOf<JSONObject>();val drafts=mutableListOf<DraftMirrorEntry>()
        for(a in 0 until accounts) {
            val owner="imap$a.example.invalid" to "user$a";val meta=JSONObject().put("host",owner.first).put("user",owner.second)
            val folders=JSONArray().put(JSONObject().put("key","INBOX")).put(JSONObject().put("key","Drafts-$a"))
            if(accounts==1)page.put("draftOwner",meta).put("folders",folders)
            sources.put(JSONObject().put("index",a).put("owner",meta).put("folder",1).put("folders",folders))
            repeat(50){i->rows+=JSONObject().put("id",rows.size).put("key","imap:$i").put("accountIndex",a).put("folder",1)}
            repeat(count){i->drafts+=Draft(owner,JSONObject().put("providerKey",if(!sparse||i%4==0)"imap:$i" else "").put("providerFolder","Drafts-$a"))}
        }
        page.put("accountCounts",sources)
        return Fixture(page,rows,drafts)
    }
    private fun compare(f:Fixture, hidden:(JSONObject)->Boolean={false}) {
        val expected=f.rows.filterNot{row->hidden(row)||f.drafts.any{it.mirrors(f.page,row)}}
        val actual=if(f.drafts.size<=2) f.rows.filterNot{row->hidden(row)||f.drafts.any{it.mirrors(f.page,row)}}
            else filterDraftMirrors(f.page,f.rows,f.drafts,hidden,::owner,::folder)
        assertEquals(expected.size,actual.size);expected.indices.forEach{assertSame(expected[it],actual[it])}
        if(f.drafts.size<=2) {
            val small=filterDraftMirrors(f.page,f.rows,f.drafts,hidden,
                {fail("small route must not build owner index");null},
                {fail("small route must not build folder index");null})
            assertEquals(expected.size,small.size);expected.indices.forEach{assertSame(expected[it],small[it])}
        }
    }
    @Test fun exactSmallAndMultiAccountDraftFoldersRetainRowOrderAndIdentity() {
        for(accounts in listOf(1,2,4,16))for(drafts in listOf(0,1,2,8,64))for(sparse in listOf(false,true)){
            val f=fixture(accounts,drafts,sparse)
            compare(f);compare(f){it.getInt("id")%3==0}
        }
    }
    @Test fun ambiguousOrMalformedHandlesAndMutableReceiptsRetainOriginalFallback() {
        val duplicate=fixture(2,8,false)
        val sources=duplicate.page.getJSONArray("accountCounts");sources.put(sources.getJSONObject(0));compare(duplicate)
        val changed=fixture(2,8,false);(changed.drafts.first() as Draft).item.put("providerKey","different");compare(changed)
        val malformed=fixture(2,8,false);malformed.page.getJSONArray("accountCounts").put(JSONObject.NULL)
        assertThrows(Exception::class.java){filterDraftMirrors(malformed.page,malformed.rows,malformed.drafts,{false},::owner,::folder)}
        compare(malformed){true};compare(malformed.copy(rows=malformed.rows.filter{it.getString("key")=="imap:49"}))
        val unusual=fixture(2,8,false);unusual.rows[0].put("accountIndex",0L);unusual.rows[1].put("folder","1");compare(unusual)
        val source=fixture(2,8,false);source.page.getJSONArray("accountCounts").getJSONObject(0).put("index","0");source.rows[0].put("accountIndex","0");compare(source)
    }
}
