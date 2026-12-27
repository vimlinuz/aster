package dev.aster

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.UUID

fun <T> publishNew(create: () -> T, rollback: (T) -> Unit, write: (T) -> Unit): T {
    val item = create()
    try {
        write(item)
        return item
    } catch (error: Exception) {
        runCatching { rollback(item) }
        throw error
    }
}

class Storage(private val resolver: ContentResolver) {
    fun delete(uri: Uri): Boolean =
        if (uri.authority == MediaStore.AUTHORITY) resolver.delete(uri, null, null) > 0
        else DocumentsContract.deleteDocument(resolver, uri)

    fun publish(task: Task, file: File): String {
        val mode = task.mode
        val name = safeName(task.title) + "." + task.extension
        val custom = task.destination.isNotEmpty()
        fun create(): Uri {
            val uri =
                if (custom) {
                    val tree = Uri.parse(task.destination)
                    val parent =
                        DocumentsContract.buildDocumentUriUsingTree(
                            tree,
                            DocumentsContract.getTreeDocumentId(tree),
                        )
                    val unique =
                        safeName(task.title) +
                            " - " +
                            UUID.randomUUID().toString().take(8) +
                            "." +
                            task.extension
                    DocumentsContract.createDocument(resolver, parent, task.mime, unique)
                } else {
                    val collection =
                        if (mode == Mode.Music) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    resolver.insert(
                        collection,
                        ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                            put(MediaStore.MediaColumns.MIME_TYPE, task.mime)
                            put(
                                MediaStore.MediaColumns.RELATIVE_PATH,
                                mode.folder + task.subfolder?.let { "$it/" }.orEmpty(),
                            )
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        },
                    )
                }
            return uri ?: throw IOException("Cannot create output")
        }
        return publishNew(::create, { delete(it) }) { uri ->
                val stream =
                    resolver.openOutputStream(uri) ?: throw IOException("Cannot open output")
                stream.use { output ->
                    file.inputStream().use { check(it.copyTo(output) == file.length()) }
                }
                if (!custom) {
                    val values =
                        ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    check(resolver.update(uri, values, null, null) == 1)
                }
            }
            .toString()
    }
}
