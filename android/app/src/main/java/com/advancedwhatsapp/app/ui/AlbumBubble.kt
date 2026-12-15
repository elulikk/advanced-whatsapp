package com.advancedwhatsapp.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.data.Message
import com.advancedwhatsapp.app.data.Thumbs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Cuántas fotos muestra el álbum cerrado: la última lleva «+N» con las que faltan. */
private const val ALBUM_PREVIEW = 4

/**
 * Varias fotos seguidas en un solo globo, en grilla de a dos, como WhatsApp (ver data/Albums.kt).
 * Tocar una foto la abre (o la baja si falta); «+N» muestra todas; mantener apretado separa el álbum en mensajes
 * sueltos, que tienen el menú de siempre (responder, reenviar, reaccionar, destacar…).
 */
@Composable
fun AlbumBubble(
    items: List<Message>, showSender: Boolean, busyIds: Set<String>,
    onOpen: (Message) -> Unit, onAutoDownload: (Message) -> Unit, onSeparate: () -> Unit,
) {
    val first = items.first()
    val last = items.last()
    var expanded by remember(first.id) { mutableStateOf(false) }
    val shown = if (expanded || items.size <= ALBUM_PREVIEW) items else items.take(ALBUM_PREVIEW)
    val hiddenCount = items.size - shown.size

    Box(Modifier.fillMaxWidth(), contentAlignment = if (first.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.width(280.dp)
                .background(if (first.fromMe) C.bubbleOut else C.bubbleIn, RoundedCornerShape(10.dp))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (showSender && !first.senderName.isNullOrBlank()) {
                Text(
                    first.senderName, color = C.accentHi, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 5.dp),
                )
            }
            shown.chunked(2).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    row.forEachIndexed { c, m ->
                        val overlay = if (hiddenCount > 0 && r * 2 + c == shown.lastIndex) "+$hiddenCount" else null
                        AlbumTile(
                            m, busy = m.id in busyIds, overlay = overlay,
                            // Una foto sola en la última fila ocupa todo el ancho
                            modifier = Modifier.weight(1f).aspectRatio(if (row.size == 1) 2f else 1f),
                            onClick = { if (overlay != null) expanded = true else onOpen(m) },
                            onLongClick = onSeparate, onAutoDownload = { onAutoDownload(m) },
                        )
                    }
                }
            }
            items.map { it.text.trim() }.filter { it.isNotEmpty() }.forEach {
                Text(linkify(it), color = C.text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 5.dp))
            }
            Row(
                Modifier.align(Alignment.End).padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("${items.size} fotos · ${bubbleTime(last.timestamp)}", color = C.text2, fontSize = 11.sp)
                if (last.fromMe) StatusTicks(last.status)
            }
        }
    }
    val reactions = items.flatMap { it.reactions }.distinct()
    if (reactions.isNotEmpty()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = if (first.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
            Text(
                reactions.joinToString(" "), fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 8.dp).background(C.surface, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumTile(
    m: Message, busy: Boolean, overlay: String?, modifier: Modifier,
    onClick: () -> Unit, onLongClick: () -> Unit, onAutoDownload: () -> Unit,
) {
    val path = m.mediaPath?.takeIf { File(it).exists() }
    // Sin bajar: se pide sola (si los ajustes de descarga automática lo permiten)
    LaunchedEffect(m.id, path) { if (path == null && m.mediaRaw != null) onAutoDownload() }
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(path?.let { Thumbs.peek(it) }) }
    LaunchedEffect(path) {
        if (path != null && bitmap == null) bitmap = withContext(Dispatchers.IO) { Thumbs.load(path) }
    }
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(C.raised)
            .combinedClickable(enabled = !busy || overlay != null, onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        if (b != null) {
            val image = remember(b) { b.asImageBitmap() }
            Image(image, "Foto", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (busy) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else if (path == null) {
            Icon(Icons.Default.Download, "Descargar foto", tint = C.text2)
        }
        if (overlay != null) {
            Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                Text(overlay, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
