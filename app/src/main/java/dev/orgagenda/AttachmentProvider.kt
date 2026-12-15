package dev.orgagenda

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AttachmentProvider : FileProvider() {
    override fun getType(uri: Uri): String = attachmentMimeType(uri.lastPathSegment.orEmpty())
}

private fun attachmentMimeType(name: String): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: when (extension) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "md" -> "text/markdown"
            "epub" -> "application/epub+zip"
            "7z" -> "application/x-7z-compressed"
            else -> "application/octet-stream"
        }
}

private fun cacheAttachment(context: Context, snapshot: Snapshot, item: RepoItem): Uri {
    val directory = context.cacheDir.resolve("attachments").resolve(item.id)
    val file = directory.resolve(item.name)
    if (!file.isFile) {
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("无法创建附件缓存")
        val tmp = File.createTempFile("blob-", ".tmp", directory)
        try {
            openBlob(snapshot.gitDir, item.id).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            tmp.delete()
        }
    }
    return FileProvider.getUriForFile(context, context.packageName + ".attachments", file)
}

internal suspend fun openAttachment(context: Context, snapshot: Snapshot, item: RepoItem) {
    try {
        val uri = withContext(Dispatchers.IO) { cacheAttachment(context, snapshot, item) }
        val view =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, attachmentMimeType(item.name))
                clipData = ClipData.newRawUri(item.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(Intent.createChooser(view, "选择应用打开"))
    } catch (_: IOException) {
        Toast.makeText(context, "无法读取附件：" + item.name, Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "未找到可打开此附件的应用", Toast.LENGTH_SHORT).show()
    }
}
