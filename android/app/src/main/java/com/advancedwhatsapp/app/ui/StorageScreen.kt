package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.data.MediaCleanup
import com.advancedwhatsapp.app.data.logged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun files(n: Int) = if (n == 1) "1 archivo" else "$n archivos"

/** Qué borrar: un tipo de archivo, de un chat o de todos (jid null). */
private data class Pending(val jid: String?, val chatName: String, val type: String?, val files: List<MediaCleanup.Entry>, val keptBytes: Long)

/** Almacenamiento: cuánto ocupa cada chat y cada tipo de archivo, y borrar por tipo (siempre con confirmación). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<MediaCleanup.Entry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var openChat by remember { mutableStateOf<MediaCleanup.ChatUsage?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var deleting by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        entries = withContext(Dispatchers.IO) { logged("StorageScreen") { MediaCleanup.scan() }.getOrNull() ?: emptyList() }
    }

    fun ask(jid: String?, name: String, type: String?) {
        val all = entries ?: return
        val files = MediaCleanup.select(all, jid, type)
        val kept = all.filter { (jid == null || it.jid == jid) && (type == null || it.type == type) && !it.removable }.sumOf { it.size }
        pending = Pending(jid, name, type, files, kept)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Almacenamiento") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { pad ->
        val all = entries
        if (all == null) {
            Column(Modifier.padding(pad).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
                Text("Calculando…", color = C.text2, modifier = Modifier.padding(top = 12.dp))
            }
            return@Scaffold
        }
        val usage = MediaCleanup.usage(all)
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(14.dp)) {
                    Text(MediaCleanup.formatSize(usage.totalBytes), color = C.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "en ${files(usage.totalFiles)} bajados. Se pueden liberar ${MediaCleanup.formatSize(usage.removableBytes)}: los mensajes quedan y " +
                            "el archivo se vuelve a bajar al abrirlo. Lo que mandaste desde este celular no se toca.",
                        color = C.text2, fontSize = 13.sp,
                    )
                }
            }
            item { Text("Por tipo", color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp)) }
            items(usage.byType.entries.sortedByDescending { it.value.bytes }.toList(), key = { "t:" + it.key }) { (type, u) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(MediaCleanup.TYPE_LABELS[type] ?: type, color = C.text)
                        Text("${MediaCleanup.formatSize(u.bytes)} · ${files(u.count)}", color = C.text2, fontSize = 13.sp)
                    }
                    TextButton(onClick = { ask(null, "todos los chats", type) }) { Text("Borrar") }
                }
            }
            item { Text("Por chat", color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 14.dp, top = 16.dp, bottom = 4.dp)) }
            items(usage.byChat, key = { "c:" + it.jid }) { chat ->
                Row(Modifier.fillMaxWidth().clickable { openChat = chat }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(chat.name, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("${MediaCleanup.formatSize(chat.bytes)} · ${chat.count}", color = C.text2, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }

        openChat?.let { chat ->
            val mine = MediaCleanup.usage(all.filter { it.jid == chat.jid })
            AlertDialog(
                onDismissRequest = { openChat = null },
                title = { Text(chat.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                text = {
                    Column {
                        Text("${MediaCleanup.formatSize(chat.bytes)} en ${files(chat.count)}", color = C.text2, modifier = Modifier.padding(bottom = 6.dp))
                        mine.byType.entries.sortedByDescending { it.value.bytes }.forEach { (type, u) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${MediaCleanup.TYPE_LABELS[type] ?: type}: ${MediaCleanup.formatSize(u.bytes)} (${u.count})", color = C.text, modifier = Modifier.weight(1f))
                                TextButton(onClick = { openChat = null; ask(chat.jid, chat.name, type) }) { Text("Borrar") }
                            }
                        }
                        TextButton(onClick = { openChat = null; ask(chat.jid, chat.name, null) }) { Text("Borrar todo de este chat") }
                    }
                },
                confirmButton = { TextButton(onClick = { openChat = null }) { Text("Cerrar") } },
            )
        }

        pending?.let { p ->
            val what = (p.type?.let { MediaCleanup.TYPE_LABELS[it]?.lowercase() ?: it } ?: "archivos") + " de " + p.chatName
            AlertDialog(
                onDismissRequest = { if (!deleting) pending = null },
                title = { Text("¿Borrar $what?") },
                text = {
                    Text(
                        if (p.files.isEmpty()) "No hay nada que se pueda borrar acá."
                        else "Se van a borrar ${files(p.files.size)} (${MediaCleanup.formatSize(p.files.sumOf { it.size })}). Los mensajes quedan y el archivo se vuelve a bajar al abrirlo." +
                            if (p.keptBytes > 0) "\n\nSe conservan ${MediaCleanup.formatSize(p.keptBytes)} que ya no se pueden volver a bajar." else "",
                    )
                },
                confirmButton = {
                    TextButton(enabled = p.files.isNotEmpty() && !deleting, onClick = {
                        deleting = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { logged("StorageScreen") { MediaCleanup.apply(p.files) }.getOrNull() }
                            deleting = false
                            pending = null
                            toast(context, if (res == null) "No se pudo borrar." else "Listo: ${files(res.files)}, ${MediaCleanup.formatSize(res.bytes)} liberados." + if (res.errors > 0) " ${res.errors} no se pudieron borrar." else "")
                            reload++
                        }
                    }) { Text(if (deleting) "Borrando…" else "Borrar") }
                },
                dismissButton = { TextButton(enabled = !deleting, onClick = { pending = null }) { Text("Cancelar") } },
            )
        }
    }
}
