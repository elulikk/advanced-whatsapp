package com.advancedwhatsapp.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.advancedwhatsapp.app.AppState
import com.advancedwhatsapp.app.ai.Psych
import com.advancedwhatsapp.app.data.Actions
import com.advancedwhatsapp.app.data.ChatLock
import com.advancedwhatsapp.app.data.Drafts
import com.advancedwhatsapp.app.data.Organization
import com.advancedwhatsapp.app.data.ShareInbox
import com.advancedwhatsapp.app.data.WaLinks
import com.advancedwhatsapp.app.gateway.GatewayService
import com.advancedwhatsapp.app.notify.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// FragmentActivity (hereda de ComponentActivity): BiometricPrompt lo necesita para pedir la huella
class MainActivity : FragmentActivity() {
    private val pendingRoute = mutableStateOf<String?>(null)   // pantalla a abrir por una notificación o un enlace
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatLock.load()
        GatewayService.start(this)
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        // Al girar el celular se recrea la actividad con el mismo intent: no hay que volver a abrir ese chat
        if (savedInstanceState == null) handle(intent)
        setContent {
            AppTheme {
                Box(Modifier.fillMaxSize()) {
                    AppNav(pendingRoute.value) { pendingRoute.value = null }
                    // Lo compartido desde otra app (debajo del bloqueo: con la app bloqueada no se puede mandar)
                    ShareInbox.pending?.let { shared -> ShareScreen(shared) { pendingRoute.value = chatRoute(it) } }
                    if (ShareInbox.preparing) SharePreparing()
                    WhatsNewDialog()
                    AppLockOverlay()   // bloqueo de la app entera (opcional), por encima de todo
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun chatRoute(jid: String) = "chat/${Uri.encode(jid)}"

    private fun handle(intent: Intent) {
        intent.getStringExtra(Notifier.EXTRA_CHAT)?.let {
            pendingRoute.value = chatRoute(it)
            return
        }
        if (intent.getBooleanExtra(Notifier.EXTRA_LOGS, false)) {
            pendingRoute.value = "logs"
            return
        }
        // Reabrir desde «Recientes» trae el mismo intent: no hay que volver a procesar el enlace
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> openLink(intent.dataString ?: return)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> receiveShare(intent)
        }
    }

    /** «Compartir › Advanced WhatsApp»: texto, fotos, videos o archivos de otra app. */
    private fun receiveShare(intent: Intent) {
        val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val target = if (Build.VERSION.SDK_INT >= 30) intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID) else null
        ShareInbox.receive(text, uris, target)
    }

    /** Un enlace wa.me o whatsapp://: abre el chat del número con su texto como borrador, sin mandar nada. */
    private fun openLink(uri: String) {
        val link = WaLinks.parse(uri) ?: return
        if (link.phone.isEmpty()) {
            // Los botones «compartir por WhatsApp» no traen número: se elige el chat
            if (link.text.isEmpty()) pendingRoute.value = "new" else ShareInbox.receive(link.text, emptyList(), null)
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val jid = WaLinks.resolveChat(link.phone) ?: return@launch
            withContext(Dispatchers.Main) {
                if (link.text.isNotEmpty()) Drafts.incoming[jid] = link.text
                pendingRoute.value = chatRoute(jid)
            }
        }
    }

    // Igual que en la PC: "en línea" solo con la app al frente
    override fun onStart() {
        super.onStart()
        AppState.foreground.value = true
        ChatLock.appReturned()   // tras un rato en segundo plano los chats bloqueados vuelven a cerrarse
        lifecycleScope.launch(Dispatchers.IO) { Actions.setPresence(true); Organization.autoArchive() }
    }

    override fun onStop() {
        AppState.foreground.value = false
        if (!isChangingConfigurations) ChatLock.appLeft()   // girar el celular no es salir de la app
        lifecycleScope.launch(Dispatchers.IO) { Actions.setPresence(false) }
        super.onStop()
    }
}

@Composable
private fun AppNav(pendingRoute: String?, onRouteOpened: () -> Unit) {
    val nav = rememberNavController()
    val conn by AppState.connection.collectAsStateWithLifecycle()
    var linkShown by remember { mutableStateOf(false) }

    // Sin vincular: se abre la pantalla de vinculación una sola vez; al conectar, se vuelve a los chats
    LaunchedEffect(conn.status) {
        val needsLink = conn.status == "qr_ready" || conn.status == "logged_out"
        val here = nav.currentDestination?.route
        if (needsLink && !linkShown && here != "link") {
            linkShown = true
            nav.navigate("link")
        } else if (conn.isConnected) {
            linkShown = false
            if (here == "link") nav.popBackStack()
        }
    }
    LaunchedEffect(pendingRoute) {
        if (pendingRoute != null) {
            nav.navigate(pendingRoute) { launchSingleTop = true }
            onRouteOpened()
        }
    }

    NavHost(navController = nav, startDestination = "chats") {
        composable("chats") {
            ChatListScreen(
                onOpen = { nav.navigate("chat/${Uri.encode(it)}") },
                onSettings = { nav.navigate("settings") },
                onStatuses = { nav.navigate("statuses") },
                onLink = { nav.navigate("link") },
                onNewChat = { nav.navigate("new") },
                onSelfAnalysis = { nav.navigate("analysis/${Uri.encode(Psych.SELF_JID)}") },
                onScheduled = { nav.navigate("scheduled") },
            )
        }
        composable("scheduled?chat={chat}", arguments = listOf(navArgument("chat") { type = NavType.StringType; nullable = true })) { e ->
            ScheduledScreen(e.arguments?.getString("chat"), onBack = { nav.popBackStack() })
        }
        composable("link") { LinkScreen(onBack = { nav.popBackStack() }) }
        composable("settings") {
            SettingsScreen(onBack = { nav.popBackStack() }, onExtras = { nav.navigate("extras/home") }, onPrivacy = { nav.navigate("privacy") }, onAbout = { nav.navigate("about") }, onAiUsage = { nav.navigate("ai-usage") }, onStorage = { nav.navigate("storage") })
        }
        composable("storage") { StorageScreen(onBack = { nav.popBackStack() }) }
        composable("ai-usage") { UsageScreen(onBack = { nav.popBackStack() }) }
        composable("privacy") { PrivacyScreen(onBack = { nav.popBackStack() }) }
        composable("about") { AboutScreen(onBack = { nav.popBackStack() }, onLogs = { nav.navigate("logs") }) }
        composable("logs") { LogScreen(onBack = { nav.popBackStack() }) }
        composable("extras/{section}", arguments = listOf(navArgument("section") { type = NavType.StringType })) { e ->
            ExtrasHost(
                e.arguments?.getString("section").orEmpty(), onBack = { nav.popBackStack() },
                onNav = { nav.navigate("extras/$it") },
                onOpenChat = { jid -> nav.navigate("chat/${Uri.encode(jid)}") },
            )
        }
        composable("status-new") { NewStatusScreen(onDone = { nav.popBackStack() }) }
        composable("statuses") {
            StatusListScreen(onBack = { nav.popBackStack() }, onNew = { nav.navigate("status-new") }, onOpenChat = { jid ->
                nav.popBackStack()
                nav.navigate("chat/${Uri.encode(jid)}")
            })
        }
        composable("new") {
            NewChatScreen(onBack = { nav.popBackStack() }, onOpen = { jid ->
                nav.popBackStack()
                nav.navigate("chat/${Uri.encode(jid)}")
            })
        }
        composable("chat/{jid}", arguments = listOf(navArgument("jid") { type = NavType.StringType })) { e ->
            val jid = e.arguments?.getString("jid").orEmpty()
            // Tocar la notificación de otro chat reusa esta pantalla: sin key, el borrador pasaría al otro contacto
            key(jid) {
                // Si el chat está bloqueado, pide contraseña o huella antes de mostrarlo
                LockGate(jid, onBack = { nav.popBackStack() }) {
                    ChatScreen(
                        jid, onBack = { nav.popBackStack() }, onAnalysis = { nav.navigate("analysis/${Uri.encode(jid)}") },
                        onScheduled = { nav.navigate("scheduled?chat=${Uri.encode(jid)}") },
                        onExtras = { nav.navigate("extras/$it") },
                        onGallery = { nav.navigate("gallery/${Uri.encode(jid)}") },
                    )
                }
            }
        }
        composable("gallery/{jid}", arguments = listOf(navArgument("jid") { type = NavType.StringType })) { e ->
            LockGate(e.arguments?.getString("jid").orEmpty(), onBack = { nav.popBackStack() }) {
                GalleryScreen(e.arguments?.getString("jid").orEmpty(), onBack = { nav.popBackStack() })
            }
        }
        composable("analysis/{jid}", arguments = listOf(navArgument("jid") { type = NavType.StringType })) { e ->
            AnalysisScreen(e.arguments?.getString("jid").orEmpty(), onBack = { nav.popBackStack() })
        }
    }
}
