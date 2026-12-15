package com.advancedwhatsapp.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.advancedwhatsapp.app.data.ShareInbox
import com.advancedwhatsapp.app.data.Shared

/** Lo compartido desde otra app: se elige a quién, se ve qué sale (con su texto) y recién ahí se manda. */
@Composable
fun ShareScreen(shared: Shared, onOpenChat: (String) -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable(shared.text) { mutableStateOf(shared.text) }
    val delivered = ShareInbox.delivered

    BackHandler { ShareInbox.discard() }
    LaunchedEffect(delivered) {
        if (delivered == null) return@LaunchedEffect
        if (delivered.size == 1) onOpenChat(delivered[0])
        else Toast.makeText(context, "Enviado a ${delivered.size} chats", Toast.LENGTH_SHORT).show()
        ShareInbox.discard()
    }

    val photos = shared.files.filter { it.kind == "image" }
    val others = shared.files.filter { it.kind != "image" }
    val summary = when {
        shared.files.isEmpty() -> "Texto"
        others.isEmpty() -> if (photos.size == 1) "1 foto" else "${photos.size} fotos"
        else -> if (shared.files.size == 1) others[0].name else "${shared.files.size} archivos"
    }
    Surface(Modifier.fillMaxSize(), color = C.panel) {
        Box(Modifier.systemBarsPadding().imePadding()) {
            ChatPicker(
                "Enviar a…", summary, onBack = { ShareInbox.discard() },
                onSend = { chats -> ShareInbox.send(chats.map { it.jid }, text) },
                preselect = shared.target, busy = ShareInbox.sending,
            ) {
                Column(Modifier.fillMaxWidth().background(C.surface).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (photos.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(photos, key = { it.file.path }) { p ->
                                AsyncImage(
                                    p.file, p.name, contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
                                )
                            }
                        }
                    }
                    others.take(3).forEach { Text("📎 ${it.name}", color = C.text2, fontSize = 13.sp, maxLines = 1) }
                    if (others.size > 3) Text("y ${others.size - 3} más", color = C.text3, fontSize = 12.sp)
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, maxLines = 4,
                        placeholder = { Text(if (shared.files.isEmpty()) "Mensaje" else "Agregá un texto") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ShareInbox.error?.let { Text(it, color = C.danger, fontSize = 13.sp) }
                }
            }
        }
    }
}

/** Mientras se copian los archivos compartidos (un video puede tardar). */
@Composable
fun SharePreparing() {
    Surface(Modifier.fillMaxSize(), color = C.panel) {
        Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.accent) }
    }
}
