package dev.aster

import android.content.ClipData
import android.content.Intent
import android.net.Uri

internal fun viewMedia(uri: Uri, mime: String) =
    Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

internal fun shareMedia(uri: Uri, mime: String) =
    Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(null, uri) }
