package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.advancedwhatsapp.app.data.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Arriba de la lista de chats, cuando hay versión nueva: estado, «Actualizar» y, al tocarlo, las novedades. */
@Composable
fun UpdateBanner() {
    val info = Updater.available ?: return
    var details by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    // Si quedó sin bajar (sin Wi-Fi, o falló), se intenta de nuevo al volver a la app
    LaunchedEffect(owner, info.version) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { withContext(Dispatchers.IO) { Updater.prepare() } }
    }
    val progress = Updater.progress
    Column(Modifier.fillMaxWidth().background(C.raised).clickable { details = true }.padding(start = 14.dp, end = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    when {
                        progress != null -> "Bajando Advanced WhatsApp ${info.version}… ${(progress * 100).toInt()} %"
                        Updater.ready != null -> "Advanced WhatsApp ${info.version} está lista"
                        else -> "Hay una versión nueva: Advanced WhatsApp ${info.version}"
                    },
                    color = C.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
                if (Updater.message.isNotEmpty()) Text(Updater.message, color = C.warn, fontSize = 12.sp)
            }
            TextButton(enabled = !Updater.working, onClick = { Updater.update() }) { Text("Actualizar", color = C.accent) }
        }
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 6.dp)) }
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text("Novedades de la ${info.version}") },
            text = {
                Column {
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        Text(info.notes.ifEmpty { "Sin notas." }, color = C.text2, fontSize = 13.sp)
                    }
                    if (Updater.message.isNotEmpty()) Text(Updater.message, color = C.warn, fontSize = 13.sp)
                    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
                }
            },
            confirmButton = {
                TextButton(enabled = !Updater.working, onClick = { Updater.update() }) { Text("Actualizar Advanced WhatsApp") }
            },
            dismissButton = { TextButton(onClick = { details = false }) { Text("Cerrar") } },
        )
    }
}
