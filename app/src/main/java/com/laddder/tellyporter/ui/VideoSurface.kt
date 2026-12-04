package com.laddder.tellyporter.ui

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.laddder.tellyporter.receiver.NativeBridge

/**
 * The decoder's output surface. It stays in the layout the whole time the app is open so a
 * session can start rendering immediately; the UI screens sit on top of it while idle.
 * Its aspect ratio follows the iPhone picture, so portrait mirroring is pillarboxed.
 */
@Composable
fun VideoSurface(videoWidth: Int, videoHeight: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val sizing = if (videoWidth > 0 && videoHeight > 0) {
            Modifier.aspectRatio(videoWidth.toFloat() / videoHeight)
        } else {
            Modifier.fillMaxSize()
        }
        AndroidView(
            modifier = sizing,
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            setSurface(holder.surface)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            setSurface(holder.surface)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            setSurface(null)
                        }
                    })
                }
            },
        )
    }
}

/** The native library may have failed to load; the Ready screen reports that, so never crash here. */
private fun setSurface(surface: Surface?) {
    runCatching { NativeBridge.nativeSetSurface(surface) }
}