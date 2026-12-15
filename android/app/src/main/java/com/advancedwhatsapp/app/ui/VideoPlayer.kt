package com.advancedwhatsapp.app.ui

import com.advancedwhatsapp.app.data.AwLog
import android.graphics.Bitmap
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.advancedwhatsapp.app.data.AutoDownload
import com.advancedwhatsapp.app.data.Message
import com.advancedwhatsapp.app.data.Thumbs
import com.advancedwhatsapp.app.data.Videos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** El video dentro de la burbuja: miniatura con ▶ si ya está bajado; si no, el botón para bajarlo. */
@Composable
fun VideoContent(m: Message, busy: Boolean, onOpen: () -> Unit) {
    val file = m.mediaPath?.let { File(it) }?.takeIf { it.exists() }
    val seconds = remember(m.id) { Videos.seconds(m.mediaRaw) }
    if (file == null) {
        val detail = remember(m.id) {
            listOf(if (seconds > 0) formatSeconds(seconds) else "", Videos.sizeLabel(AutoDownload.fileLength(m.mediaRaw)))
                .filter { it.isNotEmpty() }.joinToString(" · ")
        }
        Box(
            Modifier.fillMaxWidth().height(90.dp).background(C.raised, RoundedCornerShape(6.dp)).clickable(enabled = !busy, onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            else BubbleButton("Descargar video", Icons.Default.Download, primary = true, onClick = onOpen)
            if (detail.isNotEmpty()) {
                Text(detail, color = C.text2, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
        }
        return
    }
    var bitmap by remember(file.path) { mutableStateOf<Bitmap?>(Thumbs.peek(file.path)) }
    LaunchedEffect(file.path) {
        if (bitmap == null) bitmap = withContext(Dispatchers.IO) { Thumbs.load(file.path) }
    }
    val b = bitmap
    val ratio = if (b != null) (b.width.toFloat() / b.height).coerceIn(0.85f, 1.9f) else 1.6f
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio).padding(bottom = 3.dp).clip(RoundedCornerShape(6.dp))
            .background(Color.Black).clickable(onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        if (b != null) {
            val image = remember(b) { b.asImageBitmap() }
            Image(image, "Video", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        PlayBadge(48)
        if (seconds > 0) {
            Text(
                formatSeconds(seconds), color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            )
        }
    }
}

/** El ▶ en un círculo oscuro que va encima de las miniaturas de video. */
@Composable
fun PlayBadge(size: Int) {
    Box(Modifier.size(size.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.PlayArrow, "Reproducir video", tint = Color.White, modifier = Modifier.size((size * 2 / 3).dp))
    }
}

/**
 * Reproductor de video propio a pantalla completa: tocar la imagen muestra u oculta los controles, atrás cierra y
 * «Abrir con otra app» queda arriba. La posición se conserva si el celular gira la pantalla.
 */
@Composable
fun VideoViewer(path: String, name: String?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        var position by rememberSaveable(path) { mutableIntStateOf(0) }
        var playing by rememberSaveable(path) { mutableStateOf(true) }
        var duration by remember(path) { mutableIntStateOf(0) }
        var failed by remember(path) { mutableStateOf(false) }
        var controls by remember { mutableStateOf(true) }
        var dragging by remember { mutableStateOf<Float?>(null) }
        var player by remember { mutableStateOf<VideoView?>(null) }

        fun toggle() {
            val v = player ?: return
            if (playing) v.pause() else v.start()
            playing = !playing
        }

        LaunchedEffect(Unit) { VoicePlayer.release() }   // no suenan dos cosas a la vez
        KeepScreenOn(playing)
        DisposableEffect(owner) {
            val observer = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_PAUSE) {
                    player?.pause()
                    playing = false
                    controls = true
                }
            }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(playing, player) {
            while (playing) {
                player?.let { if (it.isPlaying) position = it.currentPosition }
                delay(250)
            }
        }
        LaunchedEffect(controls, playing, dragging) {
            if (controls && playing && dragging == null) {
                delay(3000)
                controls = false
            }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        val v = VideoView(ctx)
                        v.setOnPreparedListener {
                            duration = v.duration
                            if (position > 0) v.seekTo(position)
                            if (playing) v.start()
                        }
                        v.setOnCompletionListener {
                            playing = false
                            position = 0
                            v.seekTo(0)
                            controls = true
                        }
                        v.setOnErrorListener { _, what, extra ->
                            AwLog.w("VideoViewer", "No se pudo reproducir $path: $what/$extra")
                            failed = true
                            playing = false
                            true
                        }
                        v.setVideoPath(path)
                        addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                        player = v
                    }
                },
                onRelease = { player?.stopPlayback() },
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { controls = !controls },
            )
            if (failed) {
                Text(
                    "No se pudo reproducir este video. Probá con «Abrir con otra app», arriba.",
                    color = Color.White, fontSize = 15.sp, modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
            }
            if (controls || failed) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x66000000)), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cerrar", tint = Color.White) }
                    IconButton(onClick = { openFile(context, path, name) }) { Icon(Icons.Default.OpenInNew, "Abrir con otra app", tint = Color.White) }
                }
            }
            if (controls && !failed) {
                IconButton(
                    onClick = { toggle() },
                    modifier = Modifier.align(Alignment.Center).size(68.dp).background(Color(0x99000000), CircleShape),
                ) {
                    Icon(
                        if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pausar" else "Reproducir",
                        tint = Color.White, modifier = Modifier.size(42.dp),
                    )
                }
                Row(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x66000000)).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val shown = dragging?.let { (it * duration).toInt() } ?: position
                    Text(formatSeconds(shown / 1000), color = Color.White, fontSize = 12.sp)
                    Slider(
                        value = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = {
                            dragging?.let {
                                position = (it * duration).toInt()
                                player?.seekTo(position)
                            }
                            dragging = null
                        },
                        enabled = duration > 0,
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    )
                    Text(formatSeconds(duration / 1000), color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}
