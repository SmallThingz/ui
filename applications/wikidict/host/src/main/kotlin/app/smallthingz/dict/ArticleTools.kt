package app.smallthingz.dict

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.View
import android.widget.ImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

internal fun Line.linkedText(follow: (String) -> Unit): CharSequence {
    if (links.isEmpty()) return text
    val result = SpannableString(text)
    for (link in links) if (link.start < link.end) {
        result.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) = follow(link.target)
        }, link.start, link.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return result
}

internal class Pronunciation(private val context: Context) : AutoCloseable {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var request: (() -> Unit)? = null
    fun speak(word: String, code: String, unavailable: () -> Unit) {
        val locale = Locale.forLanguageTag(code.replace('_', '-'))
        if (locale.language.isBlank()) return unavailable()
        fun play() {
            val tts = engine ?: return
            if (tts.setLanguage(locale) < 0 ||
                tts.speak(word, TextToSpeech.QUEUE_FLUSH, null, "word") == TextToSpeech.ERROR) unavailable()
        }
        if (ready) return play()
        request = ::play
        if (engine == null) engine = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) request?.invoke() else {
                if (request != null) unavailable()
                close()
            }
            request = null
        }
    }
    fun stop() { request = null; engine?.stop() }
    override fun close() {
        stop()
        engine?.shutdown()
        engine = null
        ready = false
    }
}

// Request a bounded thumbnail only after the user enables online illustrations.
internal suspend fun ImageView.illustrate(hit: WordHit) {
    val wiki = sourceWiki(hit.edition) ?: "https://en.wiktionary.org/"
    val result = withContext(Dispatchers.IO) {
        runCatching {
            val api = wiki + "w/api.php?action=query&format=json&formatversion=2&prop=pageimages" +
                "&piprop=thumbnail%7Cname&pithumbsize=640&redirects=1&titles=" + Uri.encode(hit.title)
            val page = JSONObject(Network.read(api, 65536).decodeToString())
                .getJSONObject("query").getJSONArray("pages").getJSONObject(0)
            val src = Uri.parse(page.getJSONObject("thumbnail").getString("source"))
            require(src.scheme == "https" && src.host == "upload.wikimedia.org")
            val name = page.getString("pageimage")
            val data = Network.read(src.toString(), 2 * 1024 * 1024)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048)
            requireNotNull(BitmapFactory.decodeByteArray(data, 0, data.size)) to name
        }.getOrNull()
    } ?: return
    setImageBitmap(result.first)
    contentDescription = "Image credits: ${result.second}"
    setOnClickListener {
        val file = Uri.parse(wiki + "wiki/File:" + Uri.encode(result.second))
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, file)) }
    }
    visibility = View.VISIBLE
}
