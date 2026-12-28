package com.nymrec.recorder.core

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Size
import org.json.JSONObject
import java.io.File

data class Recording(
    val id: Long,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val dateAddedSec: Long,
    val path: String?,
)

data class RecMeta(val targetFps: Int, val avgFps: Double, val mode: String, val codec: String)

/** Output file handed to the encoder process. */
class RecOutput(val uri: Uri?, val file: File?, val pfd: ParcelFileDescriptor, val displayName: String)

sealed class EditResult {
    data object Done : EditResult()
    class NeedsConsent(val sender: IntentSender) : EditResult()
    class Failed(val message: String) : EditResult()
}

/** Movies/NymRec storage through MediaStore (scoped storage on 10+, plain files on 8–9). */
object Recordings {
    const val FOLDER = "NymRec"
    val RELATIVE = "${Environment.DIRECTORY_MOVIES}/$FOLDER"

    fun storageDescription(): String =
        if (Build.VERSION.SDK_INT >= 29) "Internal storage › $RELATIVE (MediaStore)"
        else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER).absolutePath

    private fun legacyDir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER).apply { mkdirs() }

    fun create(ctx: Context, baseName: String): RecOutput {
        val name = "$baseName.mp4"
        return if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("MediaStore refused to create $name")
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw") ?: error("Cannot open $name")
            RecOutput(uri, null, pfd, name)
        } else {
            var f = File(legacyDir(), name)
            var i = 1
            while (f.exists()) f = File(legacyDir(), "${baseName}_${i++}.mp4")
            val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
            RecOutput(null, f, pfd, f.name)
        }
    }

    /** Publish (ok) or discard the output. Returns the content Uri when published. */
    fun finish(ctx: Context, out: RecOutput, ok: Boolean, meta: RecMeta?): Uri? {
        runCatching { out.pfd.close() }
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = out.uri ?: return null
            return if (ok) {
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                meta?.let { saveMeta(ctx, uri.lastPathSegment ?: "", it) }
                uri
            } else { runCatching { ctx.contentResolver.delete(uri, null, null) }; null }
        } else {
            val f = out.file ?: return null
            if (!ok) { f.delete(); return null }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf("video/mp4")) { _, uri ->
                if (uri != null && meta != null) saveMeta(ctx, uri.lastPathSegment ?: "", meta)
            }
            meta?.let { saveMeta(ctx, "file:" + f.name, it) }
            return Uri.fromFile(f)
        }
    }

    private fun metaPrefs(ctx: Context) = ctx.getSharedPreferences("nymrec_meta", Context.MODE_PRIVATE)

    private fun saveMeta(ctx: Context, key: String, m: RecMeta) {
        metaPrefs(ctx).edit().putString(key, JSONObject().apply {
            put("t", m.targetFps); put("a", m.avgFps); put("m", m.mode); put("c", m.codec)
        }.toString()).apply()
    }

    fun meta(ctx: Context, r: Recording): RecMeta? {
        val s = metaPrefs(ctx).getString(r.id.toString(), null) ?: metaPrefs(ctx).getString("file:" + r.name, null) ?: return null
        return runCatching {
            val o = JSONObject(s); RecMeta(o.getInt("t"), o.getDouble("a"), o.optString("m"), o.optString("c"))
        }.getOrNull()
    }

    /** Average fps measured from the file itself (frame count / duration). */
    fun measureFps(ctx: Context, r: Recording): Double? = runCatching {
        if (Build.VERSION.SDK_INT < 28) return null
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, r.uri)
            val frames = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toDouble() ?: return null
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDouble() ?: return null
            if (dur > 0) frames * 1000.0 / dur else null
        } finally { runCatching { mmr.release() } }
    }.getOrNull()

    fun list(ctx: Context): List<Recording> {
        val col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DATA,
        )
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?" to arrayOf("$RELATIVE%")
        else "${MediaStore.Video.Media.DATA} LIKE ?" to arrayOf("%/${Environment.DIRECTORY_MOVIES}/$FOLDER/%")
        val out = ArrayList<Recording>()
        runCatching {
            ctx.contentResolver.query(col, proj, sel, args, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    out += Recording(
                        id, ContentUris.withAppendedId(col, id), c.getString(1) ?: "video.mp4", c.getLong(2),
                        c.getLong(3), c.getInt(4), c.getInt(5), c.getLong(6), c.getString(7),
                    )
                }
            }
        }
        return out
    }

    /** Android 11+: publish recordings left pending by a crash or a killed process. */
    fun recoverPending(ctx: Context, exclude: Uri?) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val col = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val q = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Video.Media.IS_PENDING}=1")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$RELATIVE%"))
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            ctx.contentResolver.query(col, arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.SIZE), q, null)?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(col, c.getLong(0))
                    if (uri == exclude) continue
                    if (c.getLong(1) > 4096) ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                    else ctx.contentResolver.delete(uri, null, null)
                }
            }
        }
    }

    fun thumbnail(ctx: Context, r: Recording): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(r.uri, Size(480, 480), null)
        else MediaMetadataRetriever().let { mmr ->
            try { mmr.setDataSource(ctx, r.uri); mmr.getFrameAtTime(500_000) } finally { mmr.release() }
        }
    }.getOrNull()

    fun rename(ctx: Context, r: Recording, newBase: String): EditResult {
        val clean = FileNamer.sanitize(newBase.removeSuffix(".mp4"))
        if (clean.isBlank()) return EditResult.Failed("Name cannot be empty")
        val newName = "$clean.mp4"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                ctx.contentResolver.update(r.uri, ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, newName) }, null, null)
            } else {
                val f = File(r.path ?: return EditResult.Failed("Unknown file path"))
                val nf = File(f.parentFile, newName)
                if (nf.exists()) return EditResult.Failed("A file with that name exists")
                if (!f.renameTo(nf)) return EditResult.Failed("Rename failed")
                ctx.contentResolver.update(r.uri, ContentValues().apply {
                    put(MediaStore.Video.Media.DATA, nf.absolutePath); put(MediaStore.Video.Media.DISPLAY_NAME, newName)
                }, null, null)
            }
            moveMeta(ctx, r, null)
            EditResult.Done
        } catch (e: SecurityException) {
            consent(ctx, r, e, write = true)
        } catch (e: Exception) { EditResult.Failed(e.message ?: "Rename failed") }
    }

    fun delete(ctx: Context, r: Recording): EditResult = try {
        if (Build.VERSION.SDK_INT < 29) r.path?.let { File(it).delete() }
        ctx.contentResolver.delete(r.uri, null, null)
        moveMeta(ctx, r, null)
        EditResult.Done
    } catch (e: SecurityException) {
        consent(ctx, r, e, write = false)
    } catch (e: Exception) { EditResult.Failed(e.message ?: "Delete failed") }

    private fun moveMeta(ctx: Context, r: Recording, @Suppress("UNUSED_PARAMETER") to: String?) {
        // Metadata is keyed by MediaStore id, which survives renames; nothing to do on rename.
        if (to == null && !ctx.contentResolver.query(r.uri, arrayOf(MediaStore.Video.Media._ID), null, null, null).use { it?.moveToFirst() == true }) {
            metaPrefs(ctx).edit().remove(r.id.toString()).remove("file:" + r.name).apply()
        }
    }

    private fun consent(ctx: Context, r: Recording, e: SecurityException, write: Boolean): EditResult {
        if (Build.VERSION.SDK_INT >= 30) {
            val pi = if (write) MediaStore.createWriteRequest(ctx.contentResolver, listOf(r.uri))
            else MediaStore.createDeleteRequest(ctx.contentResolver, listOf(r.uri))
            return EditResult.NeedsConsent(pi.intentSender)
        }
        if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) return EditResult.NeedsConsent(e.userAction.actionIntent.intentSender)
        return EditResult.Failed(e.message ?: "Permission denied")
    }
}
