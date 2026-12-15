package com.advancedwhatsapp.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.advancedwhatsapp.app.data.Actions
import com.advancedwhatsapp.app.data.MyStatus
import com.advancedwhatsapp.app.data.MyStatuses
import com.advancedwhatsapp.app.data.StatusViewer
import com.advancedwhatsapp.app.data.Photos
import com.advancedwhatsapp.app.data.logged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun statusColor(hex: String?): Color =
    Color(0xFF000000 or (hex?.removePrefix("#")?.toLongOrNull(16) ?: 0x005C4B))

/** «Mi estado»: el botón para publicar y lo que está programado, saliendo o publicado. */
@Composable
fun MyStatusSection(onNew: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var items by remember { mutableStateOf(emptyList<MyStatus>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<MyStatus?>(null) }

    LaunchedEffect(owner, refresh) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val fresh = withContext(Dispatchers.IO) { logged("MyStatusUi") { MyStatuses.list().first }.getOrNull() }
                if (fresh != null) items = fresh
                delay(if (fresh == null || MyStatuses.busy(items, System.currentTimeMillis() / 1000)) 3_000 else 20_000)
            }
        }
    }

    fun act(block: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { toast(context, e.message ?: "Ocurrió un error") }
            }
            refresh++
        }
    }

    Column {
        Text("Mi estado", color = C.ember, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
        Row(Modifier.fillMaxWidth().clickable(onClick = onNew).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(C.accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, null, tint = C.onAccent)
            }
            Column(Modifier.padding(start = 12.dp)) {
                Text("Nuevo estado", color = C.text, fontWeight = FontWeight.Medium)
                Text("Texto, foto o video, ahora o programado", color = C.text2, fontSize = 13.sp)
            }
        }
        items.forEach { s ->
            Row(Modifier.fillMaxWidth().clickable { selected = s }.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.padding(start = 8.dp).size(36.dp).clip(CircleShape).background(if (s.type == "text") statusColor(s.background) else C.raised),
                    contentAlignment = Alignment.Center,
                ) { Text(if (s.type == "text") "Aa" else if (s.type == "video") "🎬" else "📷", color = Color.White, fontSize = 13.sp) }
                Column(Modifier.padding(start = 20.dp).weight(1f)) {
                    Text(s.text.ifBlank { if (s.type == "video") "Video" else "Foto" }, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stateLabel(s), color = if (s.state == "failed" || s.state == "expired") C.ember else C.text2, fontSize = 13.sp)
                }
            }
        }
    }

    selected?.let { s ->
        val sent = s.state == "sent"
        // Quién lo vio (solo los publicados): se pide al abrir y se refresca mientras está abierto
        var viewers by remember(s.id) { mutableStateOf<List<StatusViewer>?>(null) }
        LaunchedEffect(s.id) {
            val id = s.messageId
            if (!sent || id == null) return@LaunchedEffect
            while (true) {
                viewers = withContext(Dispatchers.IO) { logged("MyStatusUi") { MyStatuses.viewers(id) }.getOrNull() } ?: viewers
                delay(15_000)
            }
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(if (sent) "Estado publicado" else "Estado programado") },
            text = {
                Column {
                    Text(stateLabel(s))
                    if (sent) {
                        val v = viewers
                        Text(if (v == null) "Viendo quién lo vio…" else MyStatuses.viewsLabel(v.size), color = C.accent, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                        if (!v.isNullOrEmpty()) {
                            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(top = 4.dp)) {
                                v.forEach { w ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                        Text(w.name, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text(chatTime(w.at), color = C.text3, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    s.error?.takeIf { !sent }?.let { Text(it, color = C.text2, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
                    Column(Modifier.padding(top = 10.dp)) {
                        if (sent && s.messageId != null) {
                            TextButton(onClick = { selected = null; act { MyStatuses.deletePublished(s) } }) { Text("Eliminar para todos") }
                        }
                        if (!sent && s.state != "sending") {
                            TextButton(onClick = { selected = null; act { MyStatuses.reschedule(s.id, System.currentTimeMillis() / 1000) } }) { Text("Publicar ahora") }
                            TextButton(onClick = {
                                selected = null
                                pickDateTime(context, s.at) { at -> act { MyStatuses.reschedule(s.id, at) } }
                            }) { Text("Cambiar fecha y hora") }
                        }
                        if (s.state != "sending") {
                            TextButton(onClick = { selected = null; act { MyStatuses.remove(s.id) } }) {
                                Text(if (sent) "Quitar de esta lista" else "Cancelar este estado")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Cerrar") } },
        )
    }
}

private fun stateLabel(s: MyStatus): String = when (s.state) {
    "sent" -> "Publicado " + chatTime(s.sentAt) + if (s.recipients > 0) " · para ${s.recipients} contactos" else ""
    "sending" -> "Publicando…"
    "failed" -> "No se pudo publicar"
    "expired" -> "Venció sin publicarse"
    else -> when {
        s.attempts > 0 -> "Reintentando…"
        s.at <= System.currentTimeMillis() / 1000 + 30 -> "Sale en cuanto haya conexión"
        else -> "Programado: " + scheduleLabel(s.at)
    }
}

/** Armar un estado: texto sobre un color o una foto con su texto. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewStatusScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var background by rememberSaveable { mutableStateOf(MyStatuses.BACKGROUNDS.first()) }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    var isVideo by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var audience by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        audience = withContext(Dispatchers.IO) { logged("MyStatusUi") { MyStatuses.list().second }.getOrNull() }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val video = MyStatuses.isVideo(context.contentResolver.getType(uri))
            val result = withContext(Dispatchers.IO) {
                logged("MyStatusUi") {
                    val file = Actions.importUri(uri).first
                    if (video && file.length() > MyStatuses.MAX_VIDEO_BYTES) {
                        file.delete()
                        throw IllegalStateException("El video pesa más de ${MyStatuses.sizeLabel(MyStatuses.MAX_VIDEO_BYTES)}: elegí uno más corto.")
                    }
                    if (!video) Photos.prepare(file)
                    file.absolutePath
                }
            }
            busy = false
            result.onSuccess { photo?.let { old -> File(old).delete() }; photo = it; isVideo = video }
                .onFailure { toast(context, it.message ?: "No se pudo abrir el archivo.") }
        }
    }

    fun close() {
        photo?.let { File(it).delete() }
        onDone()
    }

    fun publish(at: Long?) {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                logged("MyStatusUi") { MyStatuses.publish(text, background, photo?.let { File(it) }, at, isVideo) }
            }
            busy = false
            result.onSuccess {
                toast(context, if (at == null) "Publicando tu estado…" else "Estado programado")
                close()
            }.onFailure { toast(context, it.message ?: "No se pudo publicar.") }
        }
    }

    val ready = !busy && (photo != null || text.isNotBlank())
    Scaffold(topBar = {
        TopAppBar(title = { Text("Nuevo estado") }, navigationIcon = {
            IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().background(C.panel).imePadding().verticalScroll(rememberScrollState()).padding(14.dp)) {
            val image = photo
            if (image == null) {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 240.dp).clip(RoundedCornerShape(16.dp)).background(statusColor(background)).padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val style = TextStyle(color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center)
                    BasicTextField(
                        value = text, onValueChange = { text = it.take(MyStatuses.MAX_TEXT) }, textStyle = style,
                        cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
                        decorationBox = { field ->
                            Box(Modifier.fillMaxWidth().heightIn(min = 200.dp), contentAlignment = Alignment.Center) {
                                if (text.isEmpty()) Text("Escribí un estado", style = style, color = Color(0x99FFFFFF))
                                field()
                            }
                        },
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MyStatuses.BACKGROUNDS.forEach { hex ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(statusColor(hex))
                                .border(2.dp, if (hex == background) Color.White else Color.Transparent, CircleShape)
                                .clickable { background = hex },
                        )
                    }
                }
            } else {
                if (isVideo) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).clip(RoundedCornerShape(16.dp)).background(C.raised), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🎬", fontSize = 40.sp)
                            Text("Video · ${MyStatuses.sizeLabel(File(image).length())}", color = C.text2, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                } else {
                    AsyncImage(File(image), "Foto del estado", Modifier.fillMaxWidth().heightIn(max = 380.dp), contentScale = ContentScale.Fit)
                }
                Field(text, { text = it.take(MyStatuses.MAX_TEXT) }, if (isVideo) "Texto del video (opcional)" else "Texto de la foto (opcional)", Modifier.fillMaxWidth().padding(vertical = 10.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) {
                    Text(if (photo == null) "Elegir foto o video" else "Cambiar foto o video")
                }
                if (photo != null) {
                    TextButton(enabled = !busy, onClick = { photo?.let { File(it).delete() }; photo = null; isVideo = false }) { Text("Solo texto") }
                }
            }
            audience?.let {
                Text(
                    if (it > 1) "Lo pueden ver tus ${it - 1} contactos agendados." else "Todavía no hay contactos: esperá a que termine de sincronizar.",
                    color = C.text2, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                OutlinedButton(enabled = ready, onClick = { pickDateTime(context, null) { at -> publish(at) } }) { Text("Programar") }
                Button(enabled = ready, onClick = { publish(null) }) { Text("Publicar") }
            }
        }
    }
}
