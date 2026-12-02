package com.meld.android.local

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.meld.local.LocalCoverFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The pictures picked as covers, copied into the app's own files: what the system picker hands over can be
 * read only for a moment. Each copy has a name of its own, so the image loader never shows an old picture
 * under the address of a new one.
 */
class AndroidLocalCoverFiles(
    private val context: Context,
) : LocalCoverFiles {
    private val directory get() = File(context.filesDir, "meld-local-covers")

    override suspend fun keep(
        songId: String,
        source: String,
    ): String =
        withContext(Dispatchers.IO) {
            directory.mkdirs()
            val name = songId.filter { it.isLetterOrDigit() || it == '_' } + "-" + System.currentTimeMillis()
            val target = File(directory, name)
            val input = context.contentResolver.openInputStream(source.toUri()) ?: error("The picked picture cannot be read")
            input.use { from -> target.outputStream().use { to -> from.copyTo(to) } }
            Uri.fromFile(target).toString()
        }

    override suspend fun drop(address: String) {
        withContext(Dispatchers.IO) {
            val file = address.toUri().path?.let(::File) ?: return@withContext
            // Only what this class put there: an address from anywhere else is left alone.
            if (file.parentFile == directory) file.delete()
        }
    }
}
