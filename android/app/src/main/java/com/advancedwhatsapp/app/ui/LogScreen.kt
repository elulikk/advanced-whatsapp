package com.advancedwhatsapp.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.data.AwLog
import com.advancedwhatsapp.app.data.LogReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val ALL = 0
private const val ERRORS = 1
private const val GATEWAY = 2
private const val COPY_LINES = 1000

private fun dayName(iso: String): String =
    if (iso == LocalDate.now().toString()) "Hoy" else LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))

private fun share(c: Context, text: String, day: String) {
    try {
        val dir = File(c.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "registro_$day.txt").apply { writeText(text) }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(send, "Compartir el registro"))
    } catch (e: Exception) {
        AwLog.w("LogScreen", "No se pudo compartir el registro: ${e.message}")
        toast(c, "No se pudo compartir el registro: ${e.message}")
    }
}

/** Acerca de › Ver registro: el día elegido (hoy por defecto), solo errores o el del gateway, con búsqueda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var mode by rememberSaveable { mutableIntStateOf(ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var days by remember { mutableStateOf(listOf(day)) }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var shown by remember { mutableStateOf<List<String>>(emptyList()) }
    val list = rememberLazyListState()

    LaunchedEffect(reload) {
        days = withContext(Dispatchers.IO) {
            (listOf(LocalDate.now()) + AwLog.days(File(App.dataDir, "logs"))).distinct().map { it.toString() }
        }
    }
    LaunchedEffect(day, mode == GATEWAY, reload) {
        lines = withContext(Dispatchers.IO) { LogReader.tail(LogReader.file(App.dataDir, LocalDate.parse(day), mode == GATEWAY)) }
    }
    LaunchedEffect(lines, mode, query) {
        shown = withContext(Dispatchers.Default) { LogReader.filter(lines, mode == ERRORS, query) }
        if (shown.isNotEmpty()) list.scrollToItem(shown.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                title = { Text("Registro") },
                actions = {
                    IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, "Actualizar la lista") }
                    IconButton(enabled = shown.isNotEmpty(), onClick = {
                        clipboard.setText(AnnotatedString(shown.takeLast(COPY_LINES).joinToString("\n")))
                        toast(c, "Copiado.")
                    }) { Icon(Icons.Default.ContentCopy, "Copiar") }
                    IconButton(enabled = shown.isNotEmpty(), onClick = { share(c, shown.joinToString("\n"), day) }) {
                        Icon(Icons.Default.Share, "Compartir")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = mode == ALL, onClick = { mode = ALL }, label = { Text("Todo") })
                FilterChip(selected = mode == ERRORS, onClick = { mode = ERRORS }, label = { Text("Solo errores") })
                FilterChip(selected = mode == GATEWAY, onClick = { mode = GATEWAY }, label = { Text("Gateway") })
            }
            Selector("Día", day, days, { day = it }, display = ::dayName)
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Buscar") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
            if (shown.isEmpty()) {
                Text("No hay nada anotado con ese filtro.", color = C.text2, modifier = Modifier.padding(16.dp))
            }
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    items(shown) { line ->
                        Text(
                            line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                            color = if ("[ERROR]" in line) C.danger else if ("[AVISO]" in line) C.warn else C.text2,
                        )
                    }
                }
            }
        }
    }
}
