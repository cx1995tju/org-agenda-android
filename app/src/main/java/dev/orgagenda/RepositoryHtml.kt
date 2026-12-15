package dev.orgagenda

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import android.os.SystemClock
import android.webkit.MimeTypeMap
import android.widget.Toast
import dev.orgagenda.core.*
import fi.iki.elonen.NanoHTTPD
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/** Browsers can load relative assets from the same snapshot while the app is backgrounded. */
private class HtmlPreview(val snapshot: Snapshot, private val assets: AssetManager) :
    NanoHTTPD("127.0.0.1", 0) {
    private val token = UUID.randomUUID().toString()
    private val pages = ConcurrentHashMap.newKeySet<String>()

    private class ReaderPage(val doc: Document) {
        val links = ConcurrentHashMap.newKeySet<String>()
        val images = ConcurrentHashMap.newKeySet<String>()
    }

    private val readers = ConcurrentHashMap<String, ReaderPage>()
    private val readerIds = mutableMapOf<String, String>()

    @Synchronized
    fun url(doc: Document, line: Int, offset: Int = 0): String {
        val id =
            readerIds.getOrPut(doc.path) {
                UUID.randomUUID().toString().also { readers[it] = ReaderPage(doc) }
            }
        lastAccess = SystemClock.elapsedRealtime()
        return "http://127.0.0.1:$listeningPort/$id/document#line=$line&offset=$offset"
    }

    @Volatile
    var lastAccess = SystemClock.elapsedRealtime()
        private set

    fun url(link: RepositoryHtmlLink): String {
        pages.add(link.path)
        lastAccess = SystemClock.elapsedRealtime()
        return Uri.Builder()
            .scheme("http")
            .encodedAuthority("127.0.0.1:$listeningPort")
            .appendPath(token)
            .apply { link.path.split('/').forEach { appendPath(it) } }
            .encodedQuery(link.query)
            .encodedFragment(link.fragment)
            .build()
            .toString()
    }

    private fun mime(path: String): String? {
        if (path in pages) return "text/html"
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "css" -> "text/css"
            "js",
            "mjs" -> "application/javascript"
            "woff",
            "woff2",
            "ttf",
            "otf" -> "font/$ext"
            else ->
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf {
                    it.startsWith("image/") || it.startsWith("audio/") || it.startsWith("video/")
                }
        }
    }

    private fun rawFile(path: String): Response? {
        val item = snapshot.files[path]?.takeIf { it.kind == ItemKind.FILE } ?: return null
        val type = mime(path) ?: return null
        return newChunkedResponse(Response.Status.OK, type, openBlob(snapshot.gitDir, item.id))
    }

    private fun redirect(destination: String) =
        newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "").apply {
            addHeader("Location", destination)
        }

    private fun readerContent(page: ReaderPage, path: String, session: IHTTPSession): Response? {
        val doc = page.doc
        val asset = readerAssetMime("/" + path)
        if (asset != null) return newChunkedResponse(Response.Status.OK, asset, assets.open(path))
        when (path) {
            "document" -> {
                val html =
                    readerHtml(doc, "./") { target ->
                        imageAddress(doc.path, target)?.let {
                            if (webUri(it) == null) page.images.add(it)
                        }
                        webUri(target)?.toASCIIString()
                            ?: run {
                                page.links.add(target)
                                "follow?target=" + Uri.encode(target)
                            }
                    }
                return newFixedLengthResponse(Response.Status.OK, "text/html; charset=UTF-8", html)
            }
            "image" -> {
                val image = session.parameters["path"]?.singleOrNull() ?: return null
                if (image !in page.images) return null
                return rawFile(image)?.apply { addHeader("Content-Security-Policy", "sandbox") }
            }
            "follow" -> {
                val target = session.parameters["target"]?.singleOrNull() ?: return null
                if (target !in page.links) return null
                val html = repositoryHtmlLink(doc.path, target)
                if (html != null && snapshot.files[html.path]?.kind == ItemKind.FILE)
                    return redirect(url(html))
                val location = resolveOrgLink(snapshot.documents, doc, target)
                if (location != null) {
                    val linked = snapshot.documents.first { it.path == location.path }
                    return redirect(url(linked, location.line))
                }
                val file = attachmentPath(doc.path, target)?.let(snapshot.files::get)
                if (file?.kind != ItemKind.FILE) return null
                return newChunkedResponse(
                        Response.Status.OK,
                        "application/octet-stream",
                        openBlob(snapshot.gitDir, file.id),
                    )
                    .apply {
                        addHeader(
                            "Content-Disposition",
                            "attachment; filename*=UTF-8''" + Uri.encode(file.name),
                        )
                    }
            }
            else -> return null
        }
    }

    override fun serve(session: IHTTPSession): Response {
        fun missing() =
            newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        if (session.method != Method.GET || session.headers["host"] != "127.0.0.1:$listeningPort")
            return missing()
        val route = session.uri.removePrefix("/")
        val key = route.substringBefore('/')
        val path = route.substringAfter('/', "")
        return try {
            val response =
                if (key == token) rawFile(path)
                else readers[key]?.let { readerContent(it, path, session) }
            if (response == null) return missing()
            lastAccess = SystemClock.elapsedRealtime()
            response.apply {
                addHeader("Referrer-Policy", "no-referrer")
                addHeader("Cache-Control", "no-store")
                addHeader("X-Content-Type-Options", "nosniff")
                if (getHeader("Content-Security-Policy") == null)
                    addHeader("Content-Security-Policy", "frame-ancestors 'none'; worker-src blob:")
                addHeader("Cross-Origin-Resource-Policy", "same-origin")
            }
        } catch (_: IOException) {
            missing()
        }
    }
}

private object BrowserPages {
    private const val idleMillis = 15 * 60_000L
    private var active: HtmlPreview? = null
    private var cleanup: Job? = null

    @Synchronized
    fun url(context: Context, snapshot: Snapshot, address: HtmlPreview.() -> String): String {
        var server = active
        if (server == null || server.snapshot !== snapshot) {
            cleanup?.cancel()
            server?.stop()
            active = null
            val next = HtmlPreview(snapshot, context.assets)
            try {
                next.start()
            } catch (e: IOException) {
                next.stop()
                throw e
            }
            active = next
            server = next
            cleanup =
                CoroutineScope(Dispatchers.IO).launch {
                    do {
                        delay(idleMillis)
                    } while (!expireIfIdle(next))
                }
        }
        return server.address()
    }

    @Synchronized
    private fun expireIfIdle(server: HtmlPreview): Boolean {
        if (server !== active) return true
        if (SystemClock.elapsedRealtime() - server.lastAccess < idleMillis) return false
        active = null
        server.stop()
        return true
    }
}

internal suspend fun openRepositoryHtml(
    context: Context,
    snapshot: Snapshot,
    link: RepositoryHtmlLink,
) {
    if (!isHtmlPath(link.path) || snapshot.files[link.path]?.kind != ItemKind.FILE) {
        Toast.makeText(context, "仓库中找不到 HTML 文件：" + link.path, Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val url = withContext(Dispatchers.IO) { BrowserPages.url(context, snapshot) { url(link) } }
        openWeb(context, url, "选择浏览器")
    } catch (_: IOException) {
        Toast.makeText(context, "无法打开仓库 HTML 文件", Toast.LENGTH_SHORT).show()
    }
}

internal suspend fun openTypesetInBrowser(
    context: Context,
    snapshot: Snapshot,
    doc: Document,
    line: Int,
    offset: Int,
) {
    try {
        val url =
            withContext(Dispatchers.IO) {
                BrowserPages.url(context, snapshot) { url(doc, line, offset) }
            }
        openWeb(context, url, "选择浏览器")
    } catch (_: IOException) {
        Toast.makeText(context, "无法在浏览器中打开排版文档", Toast.LENGTH_SHORT).show()
    }
}
