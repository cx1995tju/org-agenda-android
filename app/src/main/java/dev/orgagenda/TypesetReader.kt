package dev.orgagenda

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.orgagenda.core.*
import java.io.InputStream
import java.net.URLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

private const val readerHost = "appassets.androidplatform.net"
private const val pageUrl = "https://appassets.androidplatform.net/document"

internal class TypesetView(context: Context) : WebView(context) {
    var ready = false
    var positionChanged: (Int, Int) -> Unit = { _, _ -> }
    private var queued = false

    fun capture(done: () -> Unit = {}) {
        if (!ready) {
            done()
            return
        }
        evaluateJavascript("readerPosition()") { json ->
            if (ready && json != null && json.startsWith("[")) {
                val pair = JSONArray(json)
                positionChanged(pair.getInt(0), pair.getInt(1))
            }
            done()
        }
    }

    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        if (ready && !queued) {
            queued = true
            postOnAnimation {
                queued = false
                capture()
            }
        }
    }

    fun jump(line: Int, offset: Int = 0) {
        if (ready) evaluateJavascript("readerGo($line,$offset)", null)
    }
}

private class ReaderClient(
    val context: Context,
    val html: ByteArray,
    val snapshot: Snapshot,
    val start: () -> Pair<Int, Int>,
    val follow: (String) -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        if (
            request.isForMainFrame &&
                url.scheme == "https" &&
                url.host == readerHost &&
                url.path == "/follow"
        ) {
            url.getQueryParameter("target")?.let { target ->
                (view as TypesetView).capture { follow(target) }
            }
        }
        return true
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val url = request.url
        fun response(mime: String, stream: InputStream) =
            WebResourceResponse(mime, if (mime.startsWith("text/")) "UTF-8" else null, stream)
        fun missing() =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(), null)
        if (url.host != readerHost)
            return if (!request.isForMainFrame && url.scheme in setOf("http", "https")) null
            else missing()
        if (url.scheme != "https") return missing()
        val path = url.path.orEmpty()
        return try {
            when {
                path == "/document" && request.isForMainFrame ->
                    response("text/html", html.inputStream())
                path == "/image" -> {
                    val name = url.getQueryParameter("path") ?: return missing()
                    val file =
                        snapshot.files[name]?.takeIf {
                            it.kind == ItemKind.FILE && isImagePath(name)
                        } ?: return missing()
                    response(
                        URLConnection.guessContentTypeFromName(name.lowercase())
                            ?: "application/octet-stream",
                        openBlob(snapshot.gitDir, file.id),
                    )
                }
                path in
                    setOf(
                        "/reader.js",
                        "/reader.css",
                        "/katex/katex.min.js",
                        "/katex/katex.min.css",
                    ) || fontPath.matches(path) -> {
                    val mime =
                        when (path.substringAfterLast('.')) {
                            "css" -> "text/css"
                            "js" -> "application/javascript"
                            else -> "font/woff2"
                        }
                    response(mime, context.assets.open(path.drop(1)))
                }
                else -> missing()
            }
        } catch (_: java.io.IOException) {
            missing()
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (url != pageUrl) return
        val reader = view as TypesetView
        val (line, offset) = start()
        reader.ready = true
        reader.jump(line, offset)
        reader.evaluateJavascript(
            "const initialY=scrollY; document.fonts.ready.then(()=>{if(scrollY===initialY) readerGo($line,$offset)})",
            null,
        )
    }

    private companion object {
        val fontPath = Regex("""/katex/fonts/[A-Za-z0-9_-]+\.woff2""")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun TypesetReader(
    snapshot: Snapshot,
    doc: Document,
    size: Int,
    line: Int,
    offset: Int,
    position: (Int, Int) -> Unit,
    attach: (TypesetView?) -> Unit,
    follow: (String) -> Unit,
) {
    val html by
        produceState<ByteArray?>(null, doc) {
            value = withContext(Dispatchers.Default) { readerHtml(doc).toByteArray() }
        }
    val bytes = html
    if (bytes == null) {
        LinearProgressIndicator()
        return
    }
    val currentPosition by rememberUpdatedState(position)
    val currentStart by rememberUpdatedState(line to offset)
    val currentFollow by rememberUpdatedState(follow)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            TypesetView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                }
                positionChanged = { l, o -> currentPosition(l, o) }
                webViewClient =
                    ReaderClient(context, bytes, snapshot, { currentStart }, { currentFollow(it) })
                attach(this)
                loadUrl(pageUrl)
            }
        },
        onRelease = { view ->
            view.ready = false
            attach(null)
            view.stopLoading()
            view.destroy()
        },
        update = { view ->
            val zoom = (size * view.resources.configuration.fontScale * 100 / 16).toInt()
            if (view.settings.textZoom != zoom) view.settings.textZoom = zoom
        },
    )
}
