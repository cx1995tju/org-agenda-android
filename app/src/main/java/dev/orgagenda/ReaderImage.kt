package dev.orgagenda

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.decode.SvgDecoder
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.ImageRequest
import dev.orgagenda.core.webUri
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import okio.buffer
import okio.source
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId

internal fun openWeb(context: Context, address: String, chooserTitle: String? = null) {
    val uri = webUri(address) ?: return
    try {
        val view =
            Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString()).normalizeScheme())
                .addCategory(Intent.CATEGORY_BROWSABLE)
        context.startActivity(
            if (chooserTitle == null) view else Intent.createChooser(view, chooserTitle)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可打开此网址的浏览器", Toast.LENGTH_SHORT).show()
    }
}

private data class GitBlob(val directory: File, val id: String)

internal fun openBlob(directory: File, id: String): InputStream {
    val git = Git.open(directory)
    try {
        val stream = git.repository.open(ObjectId.fromString(id), Constants.OBJ_BLOB).openStream()
        return object : FilterInputStream(stream) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    git.close()
                }
            }
        }
    } catch (e: Throwable) {
        git.close()
        throw e
    }
}

private val gitFetcher =
    Fetcher.Factory<GitBlob> { blob, options, _ ->
        Fetcher {
            val stream = openBlob(blob.directory, blob.id)
            SourceResult(
                ImageSource(stream.source().buffer(), options.context),
                null,
                DataSource.DISK,
            )
        }
    }

@Composable
internal fun ReaderImage(
    snapshot: Snapshot,
    address: String,
    label: String,
    onTap: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val remote = webUri(address) != null
    val file = snapshot.files[address]?.takeIf { it.kind == ItemKind.FILE }
    var failed by remember(address, file?.id) { mutableStateOf(false) }
    val request =
        remember(address, file?.id, snapshot.gitDir) {
            ImageRequest.Builder(context)
                .apply {
                    if (remote) data(address)
                    else if (file != null) {
                        data(GitBlob(snapshot.gitDir, file.id))
                        memoryCacheKey(snapshot.gitDir.path + "/" + file.id)
                        fetcherFactory(gitFetcher)
                    }
                    decoderFactory(SvgDecoder.Factory())
                }
                .build()
        }
    Column(
        Modifier.fillMaxWidth()
            .then(if (onTap != null) Modifier.clickable(onClick = onTap) else Modifier)
    ) {
        if (remote || file != null) {
            AsyncImage(
                request,
                contentDescription = label,
                modifier = Modifier.fillMaxWidth().heightIn(min = 16.dp, max = 480.dp),
                contentScale = ContentScale.Fit,
                onError = { failed = true },
                onSuccess = { failed = false },
            )
        }
        if (failed || (!remote && file == null))
            Text("图片无法显示 · " + label, style = MaterialTheme.typography.bodySmall)
        else if (
            label != address &&
                label != file?.name &&
                !label.startsWith("file:") &&
                !label.startsWith("./") &&
                !label.startsWith("../")
        )
            Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
