package io.github.draumaz.artlock.wallpaper

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import io.github.draumaz.artlock.App
import io.github.draumaz.artlock.data.model.WallpaperContent
import io.github.draumaz.artlock.data.model.WallpaperContentType
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The live wallpaper. (The "Animated" name is historical; it's kept because renaming the service
 * would change its component name and unset the wallpaper for everyone who has it applied.)
 */
class AnimatedWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ArtworkEngine()

    inner class ArtworkEngine : Engine() {

        // All drawing and state changes happen on the main thread; only bitmap decoding is off-thread.
        // (Drawing from two threads at once can lock the surface twice, which throws.)
        private val engineScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        private val imageRenderer = WallpaperImageRenderer()

        private var transitionJob: Job? = null

        private var currentHolder: SurfaceHolder? = null
        private var surfaceReady = false
        private var lastContent: WallpaperContent? = null

        private var currentBitmap: Bitmap? = null
        private var currentPath: String? = null

        private var currentDimLevel = 30
        private var currentBlurLevel = 0
        private var currentBlurToApply = 0
        private var currentDimToApply = 0
        private var defaultWallpaperPath: String? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            val store = (application as App).wallpaperStateStore

            engineScope.launch {
                combine(store.contentFlow, store.defaultWallpaperFlow, store.dimLevelFlow, store.blurLevelFlow) {
                        content, background, dim, blur ->
                    RenderState(content, background, dim, blur)
                }.distinctUntilChanged().collectLatest { state ->
                    currentDimLevel = state.dim
                    currentBlurLevel = state.blur
                    defaultWallpaperPath = state.background
                    lastContent = state.content
                    renderContent(state.content)
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            currentHolder = holder
            surfaceReady = true
            lastContent?.let { renderContent(it) }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            currentHolder = holder
            lastContent?.let { renderContent(it) }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            // Redraw whatever the content is: a change made while hidden (e.g. a fade-out cut short
            // because the screen was off) may not have reached the surface yet
            if (visible) lastContent?.let { renderContent(it) }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            transitionJob?.cancel()
            surfaceReady = false
            currentHolder = null
        }

        override fun onDestroy() {
            super.onDestroy()
            engineScope.cancel()
            imageRenderer.release()
            currentBitmap?.recycle()
            currentBitmap = null
        }

        private fun renderContent(content: WallpaperContent) {
            val holder = currentHolder ?: return
            val path = content.artPath()
            if (path == null) renderNone(holder) else renderStatic(holder, path)
        }

        private fun renderStatic(holder: SurfaceHolder, path: String) {
            if (!surfaceReady) return
            // The user's own background is shown as-is; effects apply to album art only
            val targetBlur = if (path == defaultWallpaperPath) 0 else currentBlurLevel
            val targetDim = if (path == defaultWallpaperPath) 0 else currentDimLevel

            // Same image: just redraw with the current effect levels
            val shownBitmap = currentBitmap
            if (shownBitmap != null && currentPath == path) {
                transitionJob?.cancel()
                currentBlurToApply = targetBlur
                currentDimToApply = targetDim
                imageRenderer.draw(holder, shownBitmap, targetDim, targetBlur)
                return
            }

            transitionJob?.cancel()
            transitionJob = engineScope.launch {
                val frame = holder.surfaceFrame
                val newBitmap = withContext(Dispatchers.IO) {
                    decodeSampledBitmap(path, frame.width().coerceAtLeast(1), frame.height().coerceAtLeast(1))
                }
                if (newBitmap == null) {
                    renderNone(holder, failedPath = path)
                    return@launch
                }

                val oldBitmap = currentBitmap
                val sourceBlur = currentBlurToApply
                val sourceDim = currentDimToApply
                currentBitmap = newBitmap
                currentPath = path
                currentBlurToApply = targetBlur
                currentDimToApply = targetDim

                if (oldBitmap != null) {
                    try {
                        animate(CROSSFADE_MS) { progress ->
                            imageRenderer.drawCrossfade(holder, oldBitmap, newBitmap, progress, sourceDim, targetDim, sourceBlur, targetBlur)
                        }
                    } finally {
                        // No longer referenced, even if the crossfade was cut short by another change
                        oldBitmap.recycle()
                    }
                }
                imageRenderer.draw(holder, newBitmap, targetDim, targetBlur)
            }
        }

        private fun renderNone(holder: SurfaceHolder, failedPath: String? = null) {
            // Nothing playing: show the user's background if they set one
            val defaultPath = fallbackPath(defaultWallpaperPath, failedPath)
            if (defaultPath != null) {
                renderStatic(holder, defaultPath)
                return
            }

            // Otherwise fade the current image out to black
            transitionJob?.cancel()
            transitionJob = engineScope.launch {
                val bitmapToFade = currentBitmap
                if (bitmapToFade == null) {
                    imageRenderer.clear(holder)
                    return@launch
                }
                val blur = currentBlurToApply
                val dim = currentDimToApply
                animate(FADE_OUT_MS) { progress -> imageRenderer.drawFadeOut(holder, bitmapToFade, progress, dim, blur) }
                // The animation stops early while not visible, so make sure the end state is drawn
                imageRenderer.clear(holder)
                bitmapToFade.recycle()
                currentBitmap = null
                currentPath = null
                currentDimToApply = 0
                currentBlurToApply = 0
            }
        }

        /** Calls [frame] with progress 0..1 about every 16ms for [durationMs], while visible. */
        private suspend fun animate(durationMs: Long, frame: (Float) -> Unit) {
            if (!ValueAnimator.areAnimatorsEnabled()) return
            val startTime = SystemClock.uptimeMillis()
            while (currentCoroutineContext().isActive && isVisible) {
                val progress = ((SystemClock.uptimeMillis() - startTime).toFloat() / durationMs).coerceIn(0f, 1f)
                frame(progress)
                if (progress >= 1f) break
                delay(16)
            }
        }

        private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? = try {
            if (!File(path).exists()) {
                null
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, options)
                options.inSampleSize = calculateInSampleSize(options.outWidth, options.outHeight, reqWidth, reqHeight)
                options.inJustDecodeBounds = false
                BitmapFactory.decodeFile(path, options)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error decoding bitmap", e)
            null
        }

        private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
            var inSampleSize = 1
            while ((height / (inSampleSize * 2) >= reqHeight && width / (inSampleSize * 2) >= reqWidth) ||
                (width / inSampleSize).toLong() * (height / inSampleSize) > 8_000_000L) {
                inSampleSize *= 2
            }
            return inSampleSize
        }
    }

    private companion object {
        const val TAG = "ArtlockWallpaper"
        const val CROSSFADE_MS = 300L
        const val FADE_OUT_MS = 600L
    }
}


private data class RenderState(val content: WallpaperContent, val background: String?, val dim: Int, val blur: Int)

internal fun WallpaperContent.artPath(): String? =
    staticImagePath?.takeIf { !trackTitle.isNullOrBlank() && contentType == WallpaperContentType.STATIC }

internal fun fallbackPath(background: String?, failedPath: String?): String? =
    background?.takeUnless { it == failedPath }
