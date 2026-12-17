package me.itishri.bolkey

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Web search: what is sent and which taps insert a link. No Android types, so plain unit tests cover it.
 * The panel shows DuckDuckGo's own light results page as it is (ordinary browsing: no key, no
 * account). Bolkey never copies results out of the page.
 */
object WebSearch {
    const val HOST = "lite.duckduckgo.com"

    /** The one request a search sends: the query, and the dark theme when the keyboard is dark. */
    fun url(query: String, dark: Boolean): String =
        "https://$HOST/lite/?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8") + if (dark) "&kae=d" else ""

    /**
     * The link a tap on [url] means, or null when the tap stays in the panel (next page, settings).
     * DuckDuckGo wraps some result links as duckduckgo.com/l/?uddg=<link>: unwrap those.
     */
    fun resultLink(url: String): String? {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = u.host?.lowercase() ?: return null
        val ddg = host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")
        if (!ddg) return url
        if (u.path?.startsWith("/l/") != true) return null
        val target = u.rawQuery?.split('&')?.firstOrNull { it.startsWith("uddg=") }?.removePrefix("uddg=") ?: return null
        return runCatching { java.net.URLDecoder.decode(target, "UTF-8") }.getOrNull()?.takeIf { resultLink(it) == it }
    }

    /** Hides sponsored rows. DuckDuckGo marks them; if it stops doing so, ads may show until a fix. */
    const val HIDE_ADS = """(function(){var s=document.createElement('style');
s.textContent='.result-sponsored,.result--ad{display:none!important}';
document.head.appendChild(s);})()"""

    /** The word being typed at the end of the query, for the spelling row. */
    fun lastWord(query: String): String = query.trimEnd().substringAfterLast(' ').filter { it.isLetter() || it == '\'' }
}

/**
 * Web search panel: a search box, a spelling row from the phone's own dictionary, and letter keys
 * that type into the box. Search shows DuckDuckGo's results in a small web view; tap a result to
 * type its link into the app, hold it to open the page in the browser.
 * Nothing goes out before Search is tapped. No history; cookies and cache are wiped on close.
 */
class WebSearchPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val act: KeyActions,
                     private val spell: (String) -> List<String>, private val back: () -> Unit) : LinearLayout(ctx) {
    private val query = StringBuilder()
    private val box = TextView(ctx)
    private val clear: KeyView
    private val row = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val rowScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
    private val letters: QwertyView
    private val typing = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val results = android.widget.FrameLayout(ctx)
    private var web: WebView? = null

    private val searchKeys = object : KeyActions {
        override fun type(text: String) { if (query.length < 200) { query.append(text); update() } }
        override fun backspace() { if (query.isNotEmpty()) { query.setLength(query.length - 1); update() } }
        override fun deleteWord() { val t = query.trimEnd(); query.setLength(t.lastIndexOf(' ') + 1); update() }
        override fun moveCursor(steps: Int) {}
        override fun enter() { search() }
        override fun showMic() {}
    }

    init {
        orientation = VERTICAL
        box.apply {
            textSize = 16f; setTextColor(pal.text); setHintTextColor(pal.muted); hint = "Search the web"
            gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.START
            background = pal.rounded(pal.key, 20)
            setPadding(pal.dp(12), 0, pal.dp(12), 0)
            val glass = context.getDrawable(R.drawable.ic_search)!!.mutate().apply { setTint(pal.muted); setBounds(0, 0, pal.dp(18), pal.dp(18)) }
            setCompoundDrawablesRelative(glass, null, null, null); compoundDrawablePadding = pal.dp(8)
            contentDescription = "Search words. Tap to change them."
            setOnClickListener { showTyping() }
        }
        clear = keys.key("Clear search", 0f, icon = R.drawable.ic_close) { query.setLength(0); showTyping() }.apply { background = pal.keyBg(pal.bg) }
        addView(LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pal.dp(2), 0, pal.dp(2))
            addView(keys.key("Back to keys", 0f, icon = R.drawable.ic_arrow_back) { back() }.apply { background = pal.keyBg(pal.bg) },
                LayoutParams(pal.dp(44), LayoutParams.MATCH_PARENT))
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { val m = pal.dp(3); setMargins(m, m, m, m) })
            addView(clear, LayoutParams(pal.dp(44), LayoutParams.MATCH_PARENT))
        }, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(44)))
        rowScroll.addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        typing.addView(rowScroll, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(48)))
        letters = QwertyView(ctx, keys, pal, searchKeys)
        typing.addView(letters, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        letters.spaceLabel = "space"
        addView(typing, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        results.visibility = View.GONE
        addView(results, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        showTyping()
    }

    /** Opened from the toolbar: start from [selected] text, if any. */
    fun open(selected: String?) {
        query.setLength(0); selected?.trim()?.take(200)?.let { query.append(it) }
        showTyping()
    }

    /** Closed: drop the page, and every cookie, cache entry and history item it left. */
    fun close() {
        web?.let { w ->
            results.removeView(w)
            w.stopLoading(); w.clearHistory(); w.clearCache(true); w.destroy()
        }
        web = null
        runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
        runCatching { WebStorage.getInstance().deleteAllData() }
        results.visibility = View.GONE
    }

    private fun showTyping() {
        results.visibility = View.GONE; typing.visibility = View.VISIBLE
        letters.reset(capitalize = false, enterIcon = R.drawable.ic_search, enterLabel = "Search")
        update()
    }

    private fun update() {
        val q = query.toString()
        box.text = q
        clear.visibility = if (q.isEmpty()) View.INVISIBLE else View.VISIBLE
        row.removeAllViews()
        val word = WebSearch.lastWord(q)
        val words = if (word.isEmpty()) emptyList() else spell(word)
        if (words.isEmpty()) {
            row.addView(TextView(context).apply {
                text = if (q.isBlank()) "Searches go to DuckDuckGo. Nothing is sent until you tap Search." else "Tap Search to send these words to DuckDuckGo"
                textSize = 13f; setTextColor(pal.muted); gravity = Gravity.CENTER_VERTICAL
                setPadding(pal.dp(12), 0, pal.dp(12), 0)
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        words.forEach { w ->
            row.addView(keys.key(w, 0f) { act.type(w) }.apply {
                textSize = 16f; background = pal.keyBg(pal.bg); setPadding(pal.dp(14), 0, pal.dp(14), 0)
                contentDescription = "Type $w"
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        rowScroll.scrollTo(0, 0)
    }

    private fun search() {
        val q = query.toString().trim()
        if (q.isEmpty()) return
        val w = web ?: makeWeb().also { web = it; results.addView(it) }
        typing.visibility = View.GONE; results.visibility = View.VISIBLE
        w.loadUrl(WebSearch.url(q, pal.dark))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb() = WebView(context).apply {
        setBackgroundColor(pal.bg)
        settings.javaScriptEnabled = true   // only to hide sponsored rows
        settings.domStorageEnabled = false
        settings.setGeolocationEnabled(false)
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.saveFormData = false
        settings.textZoom = 90
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                val host = request.url.host?.lowercase().orEmpty()
                if (host == WebSearch.HOST) return false   // next page, robot check: stay in the panel
                WebSearch.resultLink(url)?.let { act.type(it) }
                return true   // never browse away inside the keyboard
            }
            override fun onPageFinished(view: WebView, url: String?) {
                if (Uri.parse(url ?: "").host == WebSearch.HOST) view.evaluateJavascript(WebSearch.HIDE_ADS, null)
            }
        }
        setOnLongClickListener {
            val hit = hitTestResult
            val link = hit.extra?.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE }?.let(WebSearch::resultLink)
            if (link != null) runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            link != null
        }
    }
}
