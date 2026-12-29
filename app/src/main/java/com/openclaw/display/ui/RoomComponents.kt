package com.openclaw.display.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.openclaw.display.ConnectionState
import com.openclaw.display.CustomWidgetKind
import com.openclaw.display.media.NowPlayingState
import com.openclaw.display.media.RoomNotificationItem
import com.openclaw.display.parseCustomWidgetSpec
import com.openclaw.display.voice.SttState

fun connectionStatusLabel(state: ConnectionState): Pair<String, Color> = when (state) {
    is ConnectionState.Connected -> {
        val ver = state.hello.serverVersion?.let { " · v$it" }.orEmpty()
        "已连接$ver" to RoomColors.Online
    }
    is ConnectionState.Connecting -> "正在连接…" to RoomColors.Warning
    is ConnectionState.WaitingChallenge -> "握手挑战中…" to RoomColors.Warning
    is ConnectionState.Authenticating -> "正在认证…" to RoomColors.Warning
    is ConnectionState.PairingRequired -> "等待配对批准" to RoomColors.Warning
    is ConnectionState.Reconnecting -> "重连中（第 ${state.attempt} 次）" to RoomColors.Warning
    is ConnectionState.AuthFailed -> "认证失败" to RoomColors.Error
    is ConnectionState.Disconnected -> "未连接" to RoomColors.TextMuted
}

fun roomAccentColor(
    connectionState: ConnectionState,
    sttState: SttState,
    isStreaming: Boolean,
    isSpeaking: Boolean,
): Color = when {
    sttState is SttState.Listening || sttState is SttState.Partial -> RoomColors.Listening
    isSpeaking -> RoomColors.Speaking
    isStreaming -> RoomColors.Accent
    connectionState is ConnectionState.Connected -> RoomColors.Accent
    connectionState is ConnectionState.PairingRequired -> RoomColors.Warning
    connectionState is ConnectionState.AuthFailed -> RoomColors.Error
    else -> Color(0xFF475569)
}

@Composable
fun StatusPill(
    state: ConnectionState,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (label, dotColor) = connectionStatusLabel(state)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(RoomColors.SurfaceGlass)
            .border(1.dp, RoomColors.SurfaceOutline, RoundedCornerShape(50))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = RoomColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun AmbientStatusOrb(
    color: Color,
    isActive: Boolean,
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 900 else 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    Canvas(modifier = modifier.size(size)) {
        val center = this.center
        val maxR = this.size.minDimension / 2f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.55f * pulse), Color.Transparent),
                center = center,
                radius = maxR,
            ),
            radius = maxR,
            center = center,
        )
        drawCircle(
            color = color.copy(alpha = 0.85f),
            radius = maxR * 0.42f * (if (isActive) pulse else 0.92f),
            center = center,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.75f),
            radius = maxR * 0.16f,
            center = center,
        )
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, RoomColors.SurfaceOutline, RoundedCornerShape(18.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        color = RoomColors.SurfaceGlass,
        shape = RoundedCornerShape(18.dp),
    ) {
        content()
    }
}

@Composable
fun NowPlayingCard(
    state: NowPlayingState,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RoomColors.SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                val art = state.artBitmap
                if (art != null) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = RoomColors.Accent,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.artist.isNotBlank()) {
                    Text(
                        text = state.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrev, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一首", tint = RoomColors.TextPrimary)
                }
                IconButton(onClick = onPlayPause, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        tint = RoomColors.Accent,
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一首", tint = RoomColors.TextPrimary)
                }
            }
        }
    }
}

@Composable
fun NotificationsCard(
    items: List<RoomNotificationItem>,
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Notifications,
                    contentDescription = null,
                    tint = RoomColors.Accent,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("通知", style = MaterialTheme.typography.labelMedium)
            }
            items.take(2).forEach { item ->
                Column {
                    Text(
                        text = "${item.appLabel} · ${item.title.ifBlank { item.text }}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RoomColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.title.isNotBlank() && item.text.isNotBlank()) {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CustomWidgetCard(
    rawSource: String,
    modifier: Modifier = Modifier,
) {
    val spec = parseCustomWidgetSpec(rawSource)
    if (spec.kind == CustomWidgetKind.NONE) return

    GlassCard(modifier = modifier.height(92.dp)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        domStorageEnabled = false
                        cacheMode = WebSettings.LOAD_NO_CACHE
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase()
                            return scheme != "https"
                        }
                    }
                    when (spec.kind) {
                        CustomWidgetKind.HTTPS_URL -> loadUrl(spec.value)
                        CustomWidgetKind.INLINE_HTML -> loadDataWithBaseURL(
                            null,
                            wrapWidgetHtml(spec.value),
                            "text/html",
                            "UTF-8",
                            null,
                        )
                        CustomWidgetKind.NONE -> Unit
                    }
                }
            },
            update = { webView ->
                val tag = webView.tag as? String
                val nextKey = "${spec.kind.name}:${spec.value}"
                if (tag != nextKey) {
                    webView.tag = nextKey
                    when (spec.kind) {
                        CustomWidgetKind.HTTPS_URL -> webView.loadUrl(spec.value)
                        CustomWidgetKind.INLINE_HTML -> webView.loadDataWithBaseURL(
                            null,
                            wrapWidgetHtml(spec.value),
                            "text/html",
                            "UTF-8",
                            null,
                        )
                        CustomWidgetKind.NONE -> Unit
                    }
                }
            },
        )
    }
}

private fun wrapWidgetHtml(body: String): String = """
    <!doctype html>
    <html>
    <head>
      <meta name="viewport" content="width=device-width,initial-scale=1"/>
      <style>
        body {
          margin: 0;
          padding: 10px 12px;
          color: #F3F6FC;
          background: transparent;
          font-family: sans-serif;
          font-size: 13px;
          line-height: 1.4;
        }
      </style>
    </head>
    <body>$body</body>
    </html>
""".trimIndent()
