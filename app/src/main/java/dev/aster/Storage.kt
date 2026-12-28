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

    private fun create(task: Task): Uri {
        val mode = task.mode
        val name = safeName(task.title) + "." + task.extension
        val custom = task.destination.isNotEmpty()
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

    private fun finish(uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(resolver.update(uri, values, null, null) == 1)
    }

    // A pending row belongs to this attempt until publication succeeds. Android
    // expires abandoned pending rows if the app process dies.
    inner class Direct(private val task: Task, private val directory: File) {
        private var uri: Uri? = null
        var file: File? = null
            private set

        @Suppress("DEPRECATION")
        fun reserve(ext: String): File? {
            if (uri != null || task.embed != false || task.destination.isNotEmpty()) return null
            if (task.extension == "original") {
                if (ext !in setOf("mp3", "opus", "webm", "m4a")) return null
            } else if (ext != task.extension) return null
            if (directory.listFiles()?.any { it.name.endsWith(".part") } != false) return null
            return runCatching {
                    val pending = create(task.copy(format = ext))
                    uri = pending
                    resolver.openFileDescriptor(pending, "rw")?.close()
                    val column = MediaStore.MediaColumns.DATA
                    val path =
                        resolver.query(pending, arrayOf(column), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: return null
                    val output = File(path)
                    check(
                        output.isFile &&
                            output.length() == 0L &&
                            output.canWrite() &&
                            output.extension == ext
                    )
                    // Verify the provider exposes the same inode to the app and native worker.
                    resolver.openFileDescriptor(pending, "rw")!!.use {
                        val fd = android.system.Os.fstat(it.fileDescriptor)
                        val disk = android.system.Os.stat(path)
                        check(fd.st_ino == disk.st_ino && fd.st_dev == disk.st_dev)
                    }
                    file = output
                    output
                }
                .getOrNull()
        }

        fun publish(output: Task, source: File): String {
            if (file != source) return this@Storage.publish(output, source)
            val pending = requireNotNull(uri)
            finish(pending)
            uri = null
            return pending.toString()
        }

        fun discard() {
            val pending = uri ?: return
            val partial = file
            if (partial != null && partial.length() > 0) {
                // On interruption the normal downloader resumes the private part.
                val part = File(directory, "media.${partial.extension}.part")
                runCatching { partial.copyTo(part, bufferSize = 128 * 1024) }
            }
            runCatching { delete(pending) }
        }
    }

    fun publish(task: Task, file: File, checkActive: () -> Unit = {}): String {
        val custom = task.destination.isNotEmpty()
        return publishNew({ create(task) }, { delete(it) }) { uri ->
                val stream =
                    resolver.openOutputStream(uri) ?: throw IOException("Cannot open output")
                stream.use { output ->
                    file.inputStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var total = 0L
                        while (true) {
                            checkActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            total += count
                        }
                        check(total == file.length())
                    }
                }
                if (!custom) finish(uri)
            }
            .toString()
    }
}
