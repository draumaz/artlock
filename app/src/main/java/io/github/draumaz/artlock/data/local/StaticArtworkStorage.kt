package io.github.draumaz.artlock.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import io.github.draumaz.artlock.App
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.buffer
import okio.sink

/** Saves track artwork to the cache directory, keeping only the most recent files. */
class StaticArtworkStorage(
    private val context: Context
) {
    /** Saves artwork supplied by the music app. Returns the file path, or null if it couldn't be written. */
    suspend fun save(bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        writeAtomically("art_") { tempFile ->
            FileOutputStream(tempFile).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out) }
        }
    }

    /** Downloads high-resolution artwork. Returns the file path, or null on any failure. */
    suspend fun downloadAndSave(imageUrl: String): String? = withContext(Dispatchers.IO) {
        val client = (context.applicationContext as App).okHttpClient
        writeAtomically("highres_") { file ->
            val call = client.newCall(Request.Builder().url(imageUrl).build())
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                // Stay on IO until the file is closed, even if the caller cancels.
                val valid = call.execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    file.sink().buffer().use { it.writeAll(response.body.source()) }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path, bounds)
                    bounds.outWidth > 0 && bounds.outHeight > 0
                }
                continuation.resume(valid)
            }
        }
    }

    // Immutable paths keep concurrent writes independent and invalidate decoded image caches.
    private suspend fun writeAtomically(prefix: String, write: suspend (File) -> Boolean): String? {
        var pending: File? = null
        return try {
            val temp = File.createTempFile(prefix, ".tmp", context.cacheDir)
            pending = temp
            if (!write(temp)) return null
            currentCoroutineContext().ensureActive()
            val target = File(temp.parentFile, temp.nameWithoutExtension + ".jpg")
            if (!temp.renameTo(target)) return null
            prune()
            target.absolutePath
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save artwork", e)
            null
        } finally {
            pending?.delete()
        }
    }

    /** Keeps the newest [MAX_CACHED_FILES] artwork files; the current track's is always among them. */
    private fun prune() {
        context.cacheDir.listFiles { file -> file.name.endsWith(".jpg") && (file.name.startsWith("art_") || file.name.startsWith("highres_")) }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_CACHED_FILES)
            ?.forEach { it.delete() }
    }

    private companion object {
        const val TAG = "StaticArtworkStorage"
        const val MAX_CACHED_FILES = 40
    }
}
