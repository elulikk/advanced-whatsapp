package com.advancedwhatsapp.app.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.BuildConfig
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.R
import com.advancedwhatsapp.app.data.AwLog
import com.advancedwhatsapp.app.data.Changelog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val LICENSES = listOf(
    "Baileys (conexión con WhatsApp) — MIT",
    "nodejs-mobile (Node dentro de la app) — MIT",
    "Express, Pino, node-qrcode — MIT",
    "Jetpack Compose y AndroidX — Apache 2.0",
    "Kotlin y kotlinx.coroutines — Apache 2.0",
    "OkHttp y Coil — Apache 2.0",
)

private fun changelog(c: Context): List<Changelog.Release> = try {
    Changelog.parse(c.assets.open(Changelog.ASSET).bufferedReader().use { it.readText() })
} catch (e: Exception) {
    AwLog.w("Changelog", "No se pudieron leer las novedades: ${e.message}")
    emptyList()
}

/** La versión de Baileys que quedó descomprimida con el gateway; vacío si todavía no se descomprimió. */
private fun baileysVersion(c: Context): String = try {
    val pkg = File(c.filesDir, "gateway/node_modules/@whiskeysockets/baileys/package.json")
    if (pkg.exists()) JSONObject(pkg.readText()).optString("version") else ""
} catch (e: Exception) {
    AwLog.w("AboutScreen", "No se pudo leer la versión de Baileys: ${e.message}")
    ""
}

@Composable
private fun ReleasesDialog(title: String, releases: List<Changelog.Release>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                releases.forEach {
                    Text("Versión ${it.version}", color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    Text(it.body, color = C.text, fontSize = 14.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
    )
}

/** «Novedades»: se muestra sola una vez al abrir una versión nueva (no en una instalación desde cero). */
@Composable
fun WhatsNewDialog() {
    val c = LocalContext.current
    var pending by remember { mutableStateOf<List<Changelog.Release>>(emptyList()) }
    LaunchedEffect(Unit) {
        val seen = Prefs.lastSeenVersion
        val current = BuildConfig.VERSION_NAME
        if (seen == current) return@LaunchedEffect
        val news = withContext(Dispatchers.IO) {
            val info = c.packageManager.getPackageInfo(c.packageName, 0)
            val updated = seen.isNotEmpty() || info.firstInstallTime != info.lastUpdateTime
            if (updated) Changelog.since(changelog(c), seen, current) else emptyList()
        }
        if (news.isEmpty()) Prefs.lastSeenVersion = current else pending = news
    }
    if (pending.isNotEmpty()) {
        ReleasesDialog("Novedades de la ${BuildConfig.VERSION_NAME}", pending) {
            Prefs.lastSeenVersion = BuildConfig.VERSION_NAME
            pending = emptyList()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit, onLogs: () -> Unit) {
    val c = LocalContext.current
    val releases by produceState(emptyList<Changelog.Release>()) { value = withContext(Dispatchers.IO) { changelog(c) } }
    val baileys by produceState("") { value = withContext(Dispatchers.IO) { baileysVersion(c) } }
    var showNews by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                title = { Text("Acerca de") },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.app_brand), "Advanced WhatsApp", Modifier.height(56.dp))
            Text("Versión ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = C.text)
            if (baileys.isNotEmpty()) Text("Gateway: Baileys $baileys", color = C.text2, fontSize = 13.sp)
            Text("Tiniebla Studio", color = C.ember, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            Text("San Martín de los Andes, Argentina", color = C.text2, fontSize = 14.sp)
            OutlinedButton(onClick = { showNews = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Novedades") }
            OutlinedButton(onClick = onLogs, modifier = Modifier.fillMaxWidth()) { Text("Ver registro") }
            Text("Software de terceros", color = C.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            LICENSES.forEach { Text(it, color = C.text3, fontSize = 12.sp, textAlign = TextAlign.Center) }
        }
    }
    if (showNews) ReleasesDialog("Novedades", releases) { showNews = false }
}
