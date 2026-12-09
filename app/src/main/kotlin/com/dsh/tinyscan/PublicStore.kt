package com.dsh.tinyscan

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** 保存到系统相册 / 下载目录，用户能在文件管理器里找到。 */
object PublicStore {

    const val ALBUM = "tinyScan"

    class Saved(val uri: Uri, val label: String)

    @Volatile
    var lastError: String? = null
        private set

    fun saveImage(ctx: Context, name: String, write: (OutputStream) -> Unit): Saved? {
        lastError = null
        val r = save(ctx, name, "image/jpeg", Environment.DIRECTORY_PICTURES, true, write)
        if (r == null) lastError = "相册写入失败"
        return r
    }

    fun savePdf(ctx: Context, name: String, write: (OutputStream) -> Unit): Saved? {
        lastError = null
        val r = save(ctx, name, "application/pdf", Environment.DIRECTORY_DOWNLOADS, false, write)
        if (r == null) lastError = "下载目录写入失败"
        return r
    }

    /** 兜底：应用专属目录，任何系统都不需要权限。 */
    fun saveFallbackImage(ctx: Context, name: String, write: (OutputStream) -> Unit): Saved? {
        return try {
            val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: ctx.filesDir
            dir.mkdirs()
            val f = File(dir, name)
            FileOutputStream(f).use(write)
            Saved(Uri.fromFile(f), f.absolutePath)
        } catch (e: Throwable) {
            lastError = e.message
            null
        }
    }

    private fun save(
        ctx: Context, name: String, mime: String, dir: String,
        image: Boolean, write: (OutputStream) -> Unit
    ): Saved? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = ctx.contentResolver
                val collection = if (image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                                 else MediaStore.Files.getContentUri("external")
                val values = ContentValues().apply {
                    put("display_name", name)
                    put("mime_type", mime)
                    put("relative_path", "$dir/$ALBUM")
                    put("is_pending", 1)
                }
                val uri = resolver.insert(collection, values) ?: return null
                try {
                    resolver.openOutputStream(uri)?.use(write) ?: return null
                    values.clear()
                    values.put("is_pending", 0)
                    resolver.update(uri, values, null, null)
                    Saved(uri, "$dir/$ALBUM/$name")
                } catch (e: Throwable) {
                    lastError = "${e.javaClass.simpleName}: ${e.message}"
                    resolver.delete(uri, null, null)
                    null
                }
            } else {
                val base = Environment.getExternalStoragePublicDirectory(dir)
                val folder = File(base, ALBUM)
                if (!folder.exists() && !folder.mkdirs()) return null
                val file = File(folder, name)
                FileOutputStream(file).use(write)
                MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), null, null)
                Saved(Uri.fromFile(file), "$dir/$ALBUM/$name")
            }
        } catch (e: Throwable) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            null
        }
    }
}
