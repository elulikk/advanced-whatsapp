package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.clickable
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.advancedwhatsapp.app.AppState
import com.advancedwhatsapp.app.BuildConfig
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.ai.AiService
import com.advancedwhatsapp.app.ai.AutoTranscriber
import com.advancedwhatsapp.app.ai.ImageReader
import com.advancedwhatsapp.app.ai.LocalOcr
import com.advancedwhatsapp.app.ai.SmartFeatures
import com.advancedwhatsapp.app.data.Actions
import com.advancedwhatsapp.app.data.ChatLock
import com.advancedwhatsapp.app.data.Organization
import com.advancedwhatsapp.app.gateway.GatewayService
import com.advancedwhatsapp.app.gateway.PowerMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onExtras: () -> Unit = {}, onPrivacy: () -> Unit = {}, onAbout: () -> Unit = {}, onAiUsage: () -> Unit = {}, onStorage: () -> Unit = {}) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val conn by AppState.connection.collectAsStateWithLifecycle()
    var confirmUnlink by remember { mutableStateOf(false) }
    var notifications by remember { mutableStateOf(Prefs.notifications) }
    var notifyGroups by remember { mutableStateOf(Prefs.notifyGroups) }
    var haptics by remember { mutableStateOf(Prefs.haptics) }
    var powerMode by remember { mutableStateOf(Prefs.powerMode) }
    var autoTranscribe by remember { mutableStateOf(Prefs.autoTranscribe) }
    var provider by remember { mutableStateOf(Prefs.provider) }
    var lockDialog by remember { mutableStateOf("") }   // "new", "change" (pide la actual y luego la nueva), "remove"
    var biometricOn by remember { mutableStateOf(ChatLock.biometric) }
    var autoArchiveDays by remember { mutableStateOf(Prefs.autoArchiveDays) }
    var appLockOn by remember { mutableStateOf(Prefs.appLockEnabled && ChatLock.hasPassword()) }
    var appLockMinutes by remember { mutableStateOf(Prefs.appLockMinutes) }
    var secretDialog by remember { mutableStateOf("") }   // "new" (crear/cambiar), "reveal" (pide la contraseña para mostrar los ocultos)
    var needPasswordForAppLock by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Ajustes") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().background(C.panel).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Section("WhatsApp")
            Text(conn.label, color = C.text)
            conn.phone?.let { Text("+$it", color = C.text2) }
            if (conn.isPaused) {
                Text("No llegan ni salen mensajes hasta que vuelvas a conectar. La cuenta sigue vinculada.", color = C.text2, fontSize = 13.sp)
                OutlinedButton(onClick = {
                    scope.launch(Dispatchers.IO) {
                        try {
                            Actions.reconnect()
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) { toast(c, e.message ?: "No se pudo reconectar.") }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Volver a conectar") }
            } else if (conn.status != "qr_ready" && conn.status != "logged_out" && conn.status != "starting") {
                OutlinedButton(onClick = {
                    scope.launch(Dispatchers.IO) {
                        try {
                            if (conn.isConnected) Actions.pauseConnection() else Actions.reconnect()
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) { toast(c, e.message ?: "No se pudo cambiar la conexión.") }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (conn.isConnected) "Desconectar (sin desvincular)" else "Reintentar conexión ahora")
                }
            }
            if (conn.isConnected) {
                OutlinedButton(onClick = { confirmUnlink = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Desvincular esta cuenta", color = C.danger)
                }
            }

            Section("Notificaciones y lectura")
            Toggle("Avisar de mensajes y llamadas", notifications) { notifications = it; Prefs.notifications = it }
            Toggle("Avisar de mensajes de grupos", notifyGroups) { notifyGroups = it; Prefs.notifyGroups = it }
            Toggle("Vibrar al tocar botones", haptics) { haptics = it; Prefs.haptics = it }
            WhatsAppNotificationsSetting()

            Section("Privacidad y llamadas")
            Text(
                "Modo fantasma, tildes azules, visto de estados, quién ve tu última vez, filtro de llamadas y avisos de mensajes borrados.",
                color = C.text2, fontSize = 13.sp,
            )
            OutlinedButton(onClick = onPrivacy, modifier = Modifier.fillMaxWidth()) { Text("Privacidad y llamadas") }

            Section("Mensajería")
            Text(
                "Respuestas automáticas, plantillas con /atajo, destacados, envío a varios y qué hacer con los mensajes eliminados o editados.",
                color = C.text2, fontSize = 13.sp,
            )
            OutlinedButton(onClick = onExtras, modifier = Modifier.fillMaxWidth()) { Text("Mensajería extra") }

            Section("Chats bloqueados")
            Text(
                "Mantené apretado un chat de la lista para bloquearlo. Se ve apagado, sin vista previa, pide la contraseña (o la huella) para abrirse y sus notificaciones no muestran el mensaje.",
                color = C.text2, fontSize = 13.sp,
            )
            OutlinedButton(onClick = { lockDialog = if (ChatLock.hasPassword()) "change" else "new" }, modifier = Modifier.fillMaxWidth()) {
                Text(if (ChatLock.hasPassword()) "Cambiar contraseña de bloqueo" else "Crear contraseña de bloqueo")
            }
            if (ChatLock.hasPassword()) {
                if (biometricAvailable(c) || !ChatLock.biometric) {
                    Toggle("Abrir con huella", biometricOn) { biometricOn = it; ChatLock.biometric = it }
                }
                OutlinedButton(onClick = { lockDialog = "remove" }, modifier = Modifier.fillMaxWidth()) {
                    Text("Quitar contraseña y desbloquear todo", color = C.danger)
                }
            }

            Section("Organización y privacidad")
            Text(
                "Archivar solo los chats sin actividad: pasan a «Archivados» (pestaña junto a las carpetas) y vuelven si llega un mensaje, " +
                    "salvo que estén silenciados. Los fijados no se archivan.",
                color = C.text2, fontSize = 13.sp,
            )
            Selector(
                "Archivar chats inactivos", autoArchiveDays.toString(), listOf("0", "7", "14", "30", "60", "90", "180"),
                { autoArchiveDays = it.toInt(); Prefs.autoArchiveDays = autoArchiveDays; scope.launch(Dispatchers.IO) { Organization.autoArchive() } },
                { if (it == "0") "Apagado" else "Tras $it días" },
            )
            Toggle("Pedir la contraseña (o la huella) al abrir la app y al volver", appLockOn) { on ->
                if (on && !ChatLock.hasPassword()) {
                    needPasswordForAppLock = true
                } else {
                    appLockOn = on
                    Prefs.appLockEnabled = on
                    if (on) ChatLock.unlockApp()   // recién activado: esta sesión sigue abierta
                }
            }
            if (appLockOn) {
                Selector(
                    "Volver a pedirla tras estar en segundo plano", appLockMinutes.toString(), listOf("0", "1", "5", "15", "30", "60"),
                    { appLockMinutes = it.toInt(); Prefs.appLockMinutes = appLockMinutes },
                    { if (it == "0") "En cuanto vuelva" else "Más de $it min" },
                )
            }
            Text(
                "Chats ocultos: un chat bloqueado puede ocultarse (mantené apretado el chat). No aparece en la lista ni en la búsqueda, " +
                    "ni muestra notificaciones, hasta que escribas tu código secreto en el buscador.",
                color = C.text2, fontSize = 13.sp,
            )
            OutlinedButton(onClick = { secretDialog = "new" }, modifier = Modifier.fillMaxWidth(), enabled = ChatLock.hasPassword()) {
                Text(if (ChatLock.hasSecretCode()) "Cambiar código secreto" else "Crear código secreto")
            }
            if (ChatLock.hasSecretCode()) {
                OutlinedButton(
                    onClick = { if (ChatLock.revealed) ChatLock.conceal() else secretDialog = "reveal" },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (ChatLock.revealed) "Volver a ocultar los chats ocultos" else "Mostrar chats ocultos") }
            }

            OutlinedButton(onClick = onStorage, modifier = Modifier.fillMaxWidth()) { Text("Almacenamiento: qué ocupa cada chat") }

            Section("Conexión")
            Selector("Modo de batería", powerMode.key, PowerMode.entries.map { it.key }, { k ->
                powerMode = PowerMode.entries.first { it.key == k }
                Prefs.powerMode = powerMode
                GatewayService.start(c, GatewayService.ACTION_APPLY_SETTINGS)
            }, display = { k -> PowerMode.entries.first { it.key == k }.label })
            Text(powerMode.about, color = C.text2, fontSize = 13.sp)
            val pm = c.getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(c.packageName)) {
                OutlinedButton(onClick = {
                    c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
                }, modifier = Modifier.fillMaxWidth()) { Text("Permitir funcionar en segundo plano") }
            }

            Section("Inteligencia artificial")
            Selector("Proveedor preferido", provider, AiService.PROVIDERS, { provider = it; Prefs.provider = it })
            Text("El resumen de mensajes usa Claude Haiku si hay clave de Anthropic. Transcribir audios necesita clave de Groq u OpenAI.", color = C.text2, fontSize = 13.sp)
            Toggle("Transcribir audios automáticamente", autoTranscribe) {
                autoTranscribe = it
                Prefs.autoTranscribe = it
                if (it) AutoTranscriber.backlogOnce(force = true)
            }
            if (LocalOcr.available) {
                var autoOcr by remember { mutableStateOf(Prefs.autoOcr) }
                Toggle("Leer el texto de las fotos sin IA", autoOcr) {
                    autoOcr = it
                    Prefs.autoOcr = it
                    if (it) ImageReader.backlogOnce(force = true)
                }
                Text("Gratis y en el celular: la foto no sale del teléfono. Sirve para encontrarlas por lo que dicen.", color = C.text2, fontSize = 13.sp)
            }
            var autoReadImages by remember { mutableStateOf(Prefs.autoReadImages) }
            Toggle("Leer imágenes automáticamente", autoReadImages) {
                autoReadImages = it
                Prefs.autoReadImages = it
                if (it) ImageReader.backlogOnce(force = true)
            }
            Text("Las fotos que se descargan se leen solas (descripción y texto) para buscarlas por contenido. Gasta cuota de tu proveedor de IA con visión y nunca baja una foto solo para leerla; también podés leer una a mano en la burbuja.", color = C.text2, fontSize = 13.sp)
            var quickReplies by remember { mutableStateOf(SmartFeatures.quickRepliesOn) }
            Toggle("Sugerir respuestas rápidas sobre el campo de mensaje", quickReplies) {
                quickReplies = it
                SmartFeatures.quickRepliesOn = it
            }
            var dateReminders by remember { mutableStateOf(SmartFeatures.dateRemindersOn) }
            Toggle("Detectar fechas en los mensajes (⏰ para crear un recordatorio)", dateReminders) {
                dateReminders = it
                SmartFeatures.dateRemindersOn = it
            }
            var translateLang by remember { mutableStateOf(SmartFeatures.translateLang) }
            Selector("Traducir mensajes a", translateLang, SmartFeatures.LANGUAGES, { translateLang = it; SmartFeatures.translateLang = it })
            AiService.PROVIDERS.forEach { ProviderCard(it) }
            OutlinedButton(onClick = onAiUsage, modifier = Modifier.fillMaxWidth()) { Text("Uso y costo de la IA") }

            BackupSettings()
            QolSettingsSection()

            UpdateSettings()

            Section("Enlaces de WhatsApp")
            Text(
                "Para que los «Enviar WhatsApp» de las páginas (wa.me) se abran acá: activá los enlaces admitidos en la pantalla de Android.",
                color = C.text2, fontSize = 13.sp,
            )
            OutlinedButton(onClick = { openLinkSettings(c) }, modifier = Modifier.fillMaxWidth()) { Text("Abrir enlaces con esta app") }

            OutlinedButton(onClick = onAbout, modifier = Modifier.fillMaxWidth()) { Text("Acerca de, novedades y registro") }
            Text("Versión ${BuildConfig.VERSION_NAME} · Tiniebla Studio", color = C.text3, fontSize = 12.sp)
        }
    }

    when (lockDialog) {
        "new" -> NewPasswordDialog(onDone = { lockDialog = "" }, onDismiss = { lockDialog = "" })
        "change" -> AskPasswordDialog("Contraseña actual", onOk = { lockDialog = "new" }, onDismiss = { lockDialog = "" })
        "remove" -> AskPasswordDialog("Ingresá la contraseña para quitarla", onOk = { ChatLock.removePassword(); lockDialog = "" }, onDismiss = { lockDialog = "" })
    }

    when (secretDialog) {
        "new" -> NewSecretDialog(onDone = { secretDialog = "" }, onDismiss = { secretDialog = "" })
        "reveal" -> AskPasswordDialog("Ingresá la contraseña para mostrar los chats ocultos", onOk = { ChatLock.reveal(); secretDialog = "" }, onDismiss = { secretDialog = "" })
    }
    if (needPasswordForAppLock) {
        NewPasswordDialog(
            onDone = { needPasswordForAppLock = false; appLockOn = true; Prefs.appLockEnabled = true; ChatLock.unlockApp() },
            onDismiss = { needPasswordForAppLock = false },
        )
    }

    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("¿Desvincular la cuenta?") },
            text = { Text("La app deja de recibir mensajes hasta que la vuelvas a vincular. Los chats guardados en el celular no se borran.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnlink = false
                    scope.launch(Dispatchers.IO) {
                        try {
                            Actions.unlink()
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) { toast(c, e.message ?: "No se pudo desvincular.") }
                        }
                    }
                }) { Text("Desvincular", color = C.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = C.text, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 10.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun ProviderCard(provider: String) {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(Prefs.apiKey(provider)) }
    var model by remember { mutableStateOf(AiService.defaultModel(provider)) }
    var models by remember { mutableStateOf(AiService.fallbackModels(provider)) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        delay(800)   // no consultar por cada tecla
        if (key.isNotEmpty()) models = withContext(Dispatchers.IO) { AiService.listModels(provider) }
    }

    Column(Modifier.fillMaxWidth().background(C.surface, RoundedCornerShape(8.dp)).padding(10.dp)) {
        Text(provider, color = C.text, fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = key,
            onValueChange = {
                key = it.trim()
                Prefs.setApiKey(provider, it)
            },
            label = { Text("API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Selector("Modelo", model, models, {
                model = it
                Prefs.setModel(provider, it)
            })
        }
        OutlinedButton(
            enabled = key.isNotEmpty() && !busy,
            onClick = {
                busy = true
                result = null
                scope.launch {
                    val start = System.currentTimeMillis()
                    val out = withContext(Dispatchers.IO) { AiService.ask("Hola, responde únicamente con la palabra OK.", provider, model, "prueba") }
                    busy = false
                    result = if (AiService.isError(out)) out else "✓ Funciona (${System.currentTimeMillis() - start} ms)"
                }
            },
        ) { Text(if (busy) "Probando…" else "Probar conexión") }
        result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("✓")) C.accent else C.danger) }
    }
}

/**
 * Reemplazar las notificaciones de WhatsApp: el interruptor y el estado del permiso "Acceso a notificaciones",
 * que se vuelve a mirar cada vez que volvés a la app (por si lo diste en Ajustes de Android).
 */
@Composable
private fun WhatsAppNotificationsSetting() {
    val c = LocalContext.current
    var enabled by remember { mutableStateOf(Prefs.replaceWaNotifications) }
    var access by remember { mutableStateOf(com.advancedwhatsapp.app.notify.WaNotificationSilencer.hasAccess(c)) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) access = com.advancedwhatsapp.app.notify.WaNotificationSilencer.hasAccess(c)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Toggle("Reemplazar las notificaciones de WhatsApp", enabled) {
        enabled = it
        Prefs.replaceWaNotifications = it
        if (it && !access) com.advancedwhatsapp.app.notify.WaNotificationSilencer.openAccessSettings(c)
    }
    Text(
        "Borra los avisos de WhatsApp apenas llegan, mientras Advanced WhatsApp está conectado (si se desconecta, quedan los de " +
            "WhatsApp y no te perdés nada). Las llamadas no se tocan. En el reloj (Zepp u otro): dejá activada solo " +
            "Advanced WhatsApp en las alertas de apps para no recibir todo dos veces; los audios llegan ya transcriptos.",
        color = C.text2, fontSize = 12.sp,
    )
    if (enabled && !access) {
        Text(
            "Falta el permiso «Acceso a notificaciones»: tocá acá para darlo. Si aparece en gris, andá a Ajustes > Apps > " +
                "Advanced WhatsApp > ⋮ > «Permitir configuración restringida» y volvé a intentar.",
            color = C.ember, fontSize = 12.sp,
            modifier = Modifier.clickable { com.advancedwhatsapp.app.notify.WaNotificationSilencer.openAccessSettings(c) },
        )
    }
}

/** «Abrir de forma predeterminada» de la app; antes de Android 12, la ficha de la app. */
private fun openLinkSettings(c: android.content.Context) {
    val action = if (android.os.Build.VERSION.SDK_INT >= 31) Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS
    else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
    c.startActivity(Intent(action, Uri.parse("package:${c.packageName}")))
}
