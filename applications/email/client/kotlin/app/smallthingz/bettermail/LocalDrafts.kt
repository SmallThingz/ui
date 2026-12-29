package app.smallthingz.bettermail

import android.view.Choreographer
import android.view.Gravity
import android.widget.LinearLayout
import smallthingz.ui.components.NativeCompactStatusSlot
import smallthingz.ui.email.EmailPageStatus
import smallthingz.ui.interaction.view.readCachedAnimatorDurationScale
import smallthingz.ui.platform.AndroidUiFrameClock
import android.text.format.DateUtils
import smallthingz.ui.email.awaitMailDraftRead
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import smallthingz.ui.components.NativeSettingsRow
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextStyle

/** Recovery reads only this account's durable editor snapshots. */
internal fun MainActivity.showLocalDrafts(owner: JSONObject) {
    if (!model.ownsLocalDraft(owner)) return
    val rows = column()
    val summary = NativeText(this, palette.pageControls, NativeTextStyle(14f,20f)).apply {
        text = "Saved copies for ${owner.getString("user")}. Your provider may also have a copy."
        setTextColor(palette.onSurfaceVariant)
        setPadding(0,0,0,dp(12))
    }
    val status = NativeCompactStatusSlot(this, palette, AndroidUiFrameClock(Choreographer.getInstance()),
        lifecycleScope, { readCachedAnimatorDurationScale(this) }, textStyle = NativeTextStyle(14f,20f))
    rows.addView(summary,-1,-2)
    rows.addView(status, LinearLayout.LayoutParams(-2,-2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    var job: Job? = null
    var loadRevision = 0L
    showPage("Recover drafts",rows,route="local-drafts",onBack={serverSettings()},cleanup={job?.cancel()})
    fun current(): Boolean {
        if (!rows.isAttachedToWindow || model.route != "local-drafts") return false
        if (model.ownsLocalDraft(owner)) return true
        while (rows.childCount > 2) rows.removeViewAt(2)
        status.bind(EmailPageStatus.draftsFailed("Account changed. Open Recover drafts again."),palette)
        return false
    }
    fun load() {
        if (job?.isActive == true) return
        val operationId = ++loadRevision
        status.bind(EmailPageStatus.draftsLoading(operationId,model.busy.value || model.localDraftBusy.value),palette)
        job = lifecycleScope.launch {
            try {
                if (!awaitMailDraftRead(model.busy, model.localDraftBusy) { current() }) return@launch
                status.bind(EmailPageStatus.draftsLoading(operationId,false),palette)
                val result=model.localDraftRequest("draft-list",owner)
                ensureActive()
                if (!current()) return@launch
                while (rows.childCount>2) rows.removeViewAt(2)
                val entries=result.getJSONArray("drafts")
                status.bind(EmailPageStatus.draftsResult(entries.length()),palette)
                for(i in 0 until entries.length()){
                    val item=entries.getJSONObject(i)
                    val title=item.optString("subject").ifBlank { "(No subject)" }
                    val updated=DateUtils.getRelativeTimeSpanString(item.optLong("updated"),
                        System.currentTimeMillis(),DateUtils.MINUTE_IN_MILLIS).toString()
                    val detail=listOf(item.optString("to").ifBlank{"No recipient"},updated,
                        "Delivery uncertain".takeIf{item.optBoolean("uncertain")}).filterNotNull().joinToString(" · ")
                    rows.addView(NativeSettingsRow(this@showLocalDrafts,palette.settingsControls).apply{
                        bind(title,value=detail){
                            if(job?.isActive==true || !current()) return@bind
                            job=lifecycleScope.launch {
                                try {
                                    val opened=model.localDraftRequest("draft-read",owner,item)
                                    ensureActive()
                                    if(!current())return@launch
                                    val exact=opened.getJSONObject("draft")
                                    check(exact.getString("id")==item.getString("id"))
                                    val fields=opened.getJSONObject("editor").put("localDraft",exact)
                                    editor=Composer(this@showLocalDrafts,fields)
                                }catch(cancelled:CancellationException){throw cancelled}
                                catch(error:Exception){if(current())notice(error.message?:"Cannot open local draft")}
                            }
                        }
                    },-1,-2)
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(current())status.bind(EmailPageStatus.draftsFailed(error.message),palette)}
        }
    }
    load()
}
