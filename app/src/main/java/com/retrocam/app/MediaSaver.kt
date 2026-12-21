package com.retrocam.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Guarda fotos y videos juntos en la galería del teléfono: DCIM/RetroCam. */
object MediaSaver {
    const val FOLDER = "RetroCam"

    /** Fotos que todavía se están procesando/guardando (la galería espera por ellas). */
    @Volatile var inFlight = 0
    @Synchronized fun begin() { inFlight++ }
    @Synchronized fun end() { if (inFlight > 0) inFlight-- }

    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    class VideoOut(val uri: Uri?, val file: File?, val pfd: ParcelFileDescriptor?, val name: String)

    fun savePhoto(ctx: Context, bmp: Bitmap, camId: String, png: Boolean, quality: Int): Uri? {
        val ext = if (png) "png" else "jpg"
        val mime = if (png) "image/png" else "image/jpeg"
        val name = "RC_${camId}_${stamp()}.$ext"
        val fmt = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues()
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/" + FOLDER)
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
                ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(fmt, quality, it) }
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                ctx.contentResolver.update(uri, done, null, null)
                return uri
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
                dir.mkdirs()
                val f = File(dir, name)
                FileOutputStream(f).use { bmp.compress(fmt, quality, it) }
                MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
                return Uri.fromFile(f)
            }
        } catch (e: Exception) {
            return null
        }
    }

    fun createVideo(ctx: Context, camId: String): VideoOut? {
        val name = "RC_${camId}_${stamp()}.mp4"
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues()
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/" + FOLDER)
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
                val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw") ?: return null
                return VideoOut(uri, null, pfd, name)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
                dir.mkdirs()
                val f = File(dir, name)
                return VideoOut(null, f, null, name)
            }
        } catch (e: Exception) {
            return null
        }
    }

    fun finishVideo(ctx: Context, v: VideoOut, ok: Boolean) {
        try { v.pfd?.close() } catch (e: Exception) { }
        if (Build.VERSION.SDK_INT >= 29 && v.uri != null) {
            if (ok) {
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                ctx.contentResolver.update(v.uri, done, null, null)
            } else {
                try { ctx.contentResolver.delete(v.uri, null, null) } catch (e: Exception) { }
            }
        } else if (v.file != null) {
            if (ok) MediaScannerConnection.scanFile(ctx, arrayOf(v.file.absolutePath), arrayOf("video/mp4"), null)
            else v.file.delete()
        }
    }

    class Item(val uri: Uri, val name: String, val video: Boolean, val dateMs: Long, val camId: String)

    /** Lista todo lo guardado en la carpeta RetroCam (fotos y videos), lo más nuevo primero. */
    fun list(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        query(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, out)
        query(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, out)
        out.sortByDescending { it.dateMs }
        return out
    }

    private fun query(ctx: Context, base: Uri, video: Boolean, out: MutableList<Item>) {
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED)
        try {
            val sel = MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?" + (if (Build.VERSION.SDK_INT >= 29) " AND " + MediaStore.MediaColumns.IS_PENDING + " = 0" else "")
            ctx.contentResolver.query(base, proj, sel, arrayOf("RC_%"), null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: ""
                    val date = c.getLong(2) * 1000L
                    val parts = name.split("_")
                    val cam = if (parts.size >= 3) parts[1] else ""
                    out.add(Item(ContentUris.withAppendedId(base, id), name, video, date, cam))
                }
            }
        } catch (e: Exception) { }
    }
}
