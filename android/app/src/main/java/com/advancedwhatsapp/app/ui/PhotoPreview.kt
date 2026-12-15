package com.advancedwhatsapp.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.advancedwhatsapp.app.data.PhotoQueue
import java.io.File

/**
 * Las fotos antes de enviarlas: la elegida en grande, la tira de miniaturas con «Agregar otra foto», y un texto que
 * sale con la primera. `preparing` es la foto recién sacada que todavía se está achicando y enderezando.
 */
@Composable
fun PhotoPreview(
    paths: List<String>, initialCaption: String, scheduled: Boolean, preparing: Boolean, modifier: Modifier,
    onCancel: () -> Unit, onRemove: (String) -> Unit, onAddAnother: () -> Unit, onSend: (List<String>, String) -> Unit,
) {
    var caption by rememberSaveable { mutableStateOf(initialCaption) }
    // Al sumar o quitar una foto queda elegida la última
    var selected by rememberSaveable(paths.size) { mutableIntStateOf(paths.lastIndex) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val current = paths.getOrNull(selected) ?: paths.lastOrNull()
    val canAdd = paths.size < PhotoQueue.MAX && !preparing
    // Con varias fotos, un «atrás» sin querer no las borra todas de una
    val cancel = { if (paths.size > 1) confirmDiscard = true else onCancel() }
    BackHandler(onBack = cancel)

    Column(modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (current != null) {
                AsyncImage(
                    model = File(current), contentDescription = "Foto tomada", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                if (paths.size > 1) {
                    IconButton(
                        onClick = { onRemove(current) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color(0x99000000), CircleShape),
                    ) { Icon(Icons.Default.Delete, "Quitar esta foto", tint = Color.White) }
                }
            }
        }
        val strip = rememberLazyListState()
        LaunchedEffect(paths.size) { strip.scrollToItem(paths.lastIndex.coerceAtLeast(0)) }
        LazyRow(
            state = strip, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(paths, key = { it }) { path ->
                AsyncImage(
                    model = File(path), contentDescription = "Ver esta foto", contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                        .border(2.dp, if (path == current) C.accent else Color.Transparent, RoundedCornerShape(6.dp))
                        .clickable { selected = paths.indexOf(path) },
                )
            }
            item(key = "agregar") {
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(C.raised)
                        .clickable(enabled = canAdd, onClick = onAddAnother),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preparing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.AddAPhoto, "Agregar otra foto", tint = if (canAdd) C.text else C.text3)
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(C.surface).padding(4.dp), verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = cancel) { Icon(Icons.Default.Close, if (paths.size > 1) "Descartar fotos" else "Descartar foto") }
            TextField(
                value = caption, onValueChange = { caption = it }, placeholder = { Text("Agregá un texto") },
                modifier = Modifier.weight(1f).heightIn(max = 140.dp), shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = C.raised, unfocusedContainerColor = C.raised,
                ),
            )
            if (paths.size > 1) {
                Text("${paths.size}", color = C.text2, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp, bottom = 16.dp))
            }
            IconButton(
                onClick = { onSend(paths, caption) }, enabled = !preparing,
                modifier = Modifier.padding(start = 4.dp).background(C.accent, CircleShape),
            ) {
                val what = if (paths.size > 1) "${paths.size} fotos" else "foto"
                if (scheduled) Icon(Icons.Default.Schedule, "Programar $what", tint = C.onAccent)
                else Icon(Icons.AutoMirrored.Filled.Send, "Enviar $what", tint = C.onAccent)
            }
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("¿Descartar las ${paths.size} fotos?") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onCancel() }) { Text("Descartar") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Seguir") } },
        )
    }
}
