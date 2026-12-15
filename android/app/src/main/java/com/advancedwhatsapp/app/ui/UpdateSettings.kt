package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.BuildConfig
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.data.UpdateException
import com.advancedwhatsapp.app.data.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ajustes > Actualizaciones: búsqueda automática, con qué red bajar, botón de buscar, novedades e instalación. */
@Composable
fun UpdateSettings() {
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(Prefs.autoUpdate) }
    var overData by remember { mutableStateOf(Prefs.updateOverData) }
    var searching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val found = Updater.available
    val progress = Updater.progress

    Text("Actualizaciones", color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Buscar actualizaciones automáticamente", color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 10.dp))
        Switch(checked = auto, onCheckedChange = { auto = it; Prefs.autoUpdate = it })
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Bajarlas también con datos móviles", color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 10.dp))
        Switch(checked = overData, onCheckedChange = { overData = it; Prefs.updateOverData = it })
    }
    OutlinedButton(enabled = !searching && !Updater.working, onClick = {
        searching = true
        status = "Buscando…"
        scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { Updater.check() }
                Updater.found(info)
                Updater.message = ""
                status = if (info == null) "Tenés la última versión (${BuildConfig.VERSION_NAME})." else ""
                withContext(Dispatchers.IO) { Updater.prepare() }
            } catch (e: UpdateException) {
                status = e.message.orEmpty()
            }
            searching = false
        }
    }) { Text("Buscar actualizaciones") }
    if (found != null) {
        Text(
            if (Updater.ready != null) "La ${found.version} está lista para instalar." else "Hay una versión nueva: ${found.version}",
            color = C.text, fontSize = 13.sp,
        )
        OutlinedButton(enabled = !Updater.working, onClick = { Updater.update() }) {
            Text("Actualizar Advanced WhatsApp a ${found.version}")
        }
    }
    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
    if (status.isNotEmpty()) Text(status, color = C.text2, fontSize = 13.sp)
    if (found != null && Updater.message.isNotEmpty()) Text(Updater.message, color = C.warn, fontSize = 13.sp)
    found?.let {
        Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            Text("Novedades de la versión ${it.version}", color = C.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(it.notes.ifEmpty { "Sin notas." }, color = C.text2, fontSize = 13.sp)
        }
    }
    Text("Las versiones salen de GitHub Releases (${Updater.repo}).", color = C.text3, fontSize = 12.sp)
}
