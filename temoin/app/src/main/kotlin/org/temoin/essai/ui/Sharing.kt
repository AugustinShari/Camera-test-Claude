package org.temoin.essai.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Ouvre le menu de partage d'Android sur ce seul fichier, en lecture seule. */
fun share(context: Context, file: File, type: String, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fichiers", file)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(send, title))
}
