package dev.nemurilink.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Minimal read-only provider so the paper-sheet PDF / QR PNG in the
 * app cache can be shared/printed via content:// URIs without any
 * storage permission. Only files directly under cacheDir/shared are
 * served, and only with a per-intent URI grant.
 */
class ShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment ?: throw FileNotFoundException(uri.toString())
        if (name.contains("/") || name.contains("..")) {
            throw FileNotFoundException(uri.toString())
        }
        val file = File(File(context!!.cacheDir, "shared"), name)
        if (!file.exists()) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        when {
            uri.lastPathSegment?.endsWith(".pdf") == true -> "application/pdf"
            uri.lastPathSegment?.endsWith(".png") == true -> "image/png"
            else -> "application/octet-stream"
        }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
