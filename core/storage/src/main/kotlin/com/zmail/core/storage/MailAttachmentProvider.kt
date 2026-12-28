package com.zmail.core.storage

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

/**
 * Only ACTION_VIEW recipients get access to one immutable attachment. Never expose the
 * entire blob directory (it also contains unsent drafts), or copy a file to share it.
 */
class MailAttachmentProvider : ContentProvider() {
    override fun onCreate() = true

    private fun resolve(uri: Uri): File {
        val ctx = requireNotNull(context)
        val segments = uri.pathSegments
        if (uri.authority != authority(ctx) || segments.size != 2) throw FileNotFoundException()
        return attachmentFile(ctx, segments.first()) ?: throw FileNotFoundException("附件已清理")
    }

    override fun getType(uri: Uri): String = mimeType(uri.getQueryParameter(TYPE))

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("附件只允许读取")
        val file = resolve(uri)
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        BlobStore.recordAccess(file)
        return descriptor
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val columns = projection?.filter { it in META }?.toTypedArray() ?: META
        val cursor = MatrixCursor(columns, 1)
        val file = try { resolve(uri) } catch (_: FileNotFoundException) { return cursor }
        val row = cursor.newRow()
        for (column in columns) {
            when (column) {
                OpenableColumns.DISPLAY_NAME -> row.add(uri.lastPathSegment)
                OpenableColumns.SIZE -> row.add(file.length())
            }
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    companion object {
        private const val TYPE = "type"
        private val META = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        private val KEY = Regex("att_[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
        private val MIME = Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")

        private fun authority(context: Context) = "${context.packageName}.mailattachment"
        private fun mimeType(type: String?) = type?.substringBefore(';')?.trim()?.lowercase()
            ?.takeIf(MIME::matches) ?: "application/octet-stream"

        private fun attachmentFile(context: Context, key: String): File? {
            if (!KEY.matches(key)) return null
            val file = File(BlobStore.directory(context.filesDir), key)
            return file.takeIf { it.isFile && !Files.isSymbolicLink(it.toPath()) }
        }

        /** Check availability on an IO dispatcher before launching an external viewer. */
        fun viewIntent(context: Context, key: String?, displayName: String, type: String): Intent? {
            if (key == null || attachmentFile(context, key) == null) return null
            val mime = mimeType(type)
            val uri = Uri.Builder().scheme("content").authority(authority(context))
                .appendPath(key).appendPath(displayName).appendQueryParameter(TYPE, mime).build()
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newRawUri("附件", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        /** Old versions only wrote disposable viewer copies to this exact cache directory. */
        fun removeLegacyCopies(cacheDir: File) {
            val directory = File(cacheDir, "shared_attachments")
            if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) return
            for (child in directory.listFiles().orEmpty()) {
                if (child.name.toLongOrNull() == null || !child.isDirectory ||
                    Files.isSymbolicLink(child.toPath())) continue
                child.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                child.delete()
            }
            directory.delete()
        }
    }
}
