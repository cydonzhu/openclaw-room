package com.openclaw.display.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import com.openclaw.display.BackgroundType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-bleed room background supporting:
 * - Default ambient gradient reacting to room state (idle / listening / thinking / speaking)
 * - Custom imported image copied to private app storage
 * - Custom imported muted looping video
 */
@Composable
fun RoomBackground(
    backgroundType: BackgroundType,
    backgroundPath: String?,
    accentTint: Color,
    nightDim: Boolean,
    modifier: Modifier = Modifier,
) {
    val animatedTint by animateColorAsState(
        targetValue = accentTint,
        animationSpec = tween(durationMillis = 800),
        label = "bg_tint",
    )

    Box(modifier = modifier.fillMaxSize().background(RoomColors.Background)) {
        when {
            backgroundType == BackgroundType.IMAGE && !backgroundPath.isNullOrBlank() -> {
                var bitmap by remember(backgroundPath) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(backgroundPath) {
                    bitmap = withContext(Dispatchers.IO) {
                        val file = File(backgroundPath)
                        if (file.exists()) {
                            runCatching { decodeSampledBitmap(file.absolutePath, 1920, 1080) }.getOrNull()
                        } else {
                            null
                        }
                    }
                }
                val loaded = bitmap
                if (loaded != null) {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    DefaultAmbientGradient(animatedTint)
                }
            }
            backgroundType == BackgroundType.VIDEO && !backgroundPath.isNullOrBlank() && File(backgroundPath).exists() -> {
                LoopingMutedVideo(path = backgroundPath, modifier = Modifier.fillMaxSize())
            }
            else -> DefaultAmbientGradient(animatedTint)
        }

        // Readability scrim so white clock/captions stay crisp on any photo or video.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x66090C12),
                            Color(0x40090C12),
                            Color(0xB8090C12),
                        )
                    )
                )
        )

        if (nightDim) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
            )
        }
    }
}

@Composable
private fun DefaultAmbientGradient(tint: Color) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        tint.copy(alpha = 0.28f),
                        Color(0xFF0E1624),
                        RoomColors.Background,
                    ),
                    radius = 1200f,
                )
            )
    )
}

@Composable
private fun LoopingMutedVideo(path: String, modifier: Modifier = Modifier) {
    var viewRef by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(path) {
        onDispose {
            runCatching { viewRef?.stopPlayback() }
            viewRef = null
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            VideoView(ctx).apply {
                viewRef = this
                setOnPreparedListener { mp ->
                    mp.isLooping = true
                    mp.setVolume(0f, 0f)
                    start()
                }
                setVideoURI(Uri.fromFile(File(path)))
            }
        },
        update = { view ->
            if (!view.isPlaying) {
                runCatching { view.start() }
            }
        },
    )
}

private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var inSampleSize = 1
    if (bounds.outHeight > reqHeight || bounds.outWidth > reqWidth) {
        val halfHeight = bounds.outHeight / 2
        val halfWidth = bounds.outWidth / 2
        while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
            inSampleSize *= 2
        }
    }
    val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
    return BitmapFactory.decodeFile(path, opts)
}
