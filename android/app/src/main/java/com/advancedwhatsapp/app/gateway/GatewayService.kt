package com.advancedwhatsapp.app.gateway

import com.advancedwhatsapp.app.BuildConfig
import com.advancedwhatsapp.app.data.logged
import com.advancedwhatsapp.app.data.AwLog
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.AppState
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.R
import com.advancedwhatsapp.app.data.Db
import com.advancedwhatsapp.app.data.LinkPreviews
import com.advancedwhatsapp.app.data.MediaCleanup
import com.advancedwhatsapp.app.data.Thumbs
import com.advancedwhatsapp.app.widget.UnreadWidget
import com.advancedwhatsapp.app.notify.Notifier
import com.advancedwhatsapp.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/**
 * Servicio en primer plano: recibe los eventos del gateway, lo vigila y mantiene la app viva con la pantalla apagada.
 */
class GatewayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val webhook = WebhookServer()
    private var wakeLock: PowerManager.WakeLock? = null
    private var bound = false
    @Volatile private var screenOn = true
    private val wake = Channel<Unit>(Channel.CONFLATED)   // despierta al vigilante (pantalla, despertador)
    private var watchingScreen = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            screenOn = intent?.action == Intent.ACTION_SCREEN_ON
            applyPower()
            wake.trySend(Unit)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit

        // Android vuelve a crear el servicio solo mientras siga el bind
        override fun onServiceDisconnected(name: ComponentName?) = nodeDied()

        // Si un reinicio no llega a arrancar a tiempo, Android da la conexión por perdida y no insiste
        override fun onBindingDied(name: ComponentName?) {
            AwLog.w(TAG, "Android dio por perdida la conexión con Node; se vuelve a pedir.")
            rebindNode()
        }
    }

    private val restarts = RestartMonitor()
    @Volatile private var killReason: String? = null

    private fun nodeDied() {
        val exit = File(App.dataDir, NodeService.EXIT_FILE)
        val told = if (exit.exists()) logged("GatewayService") { exit.readText().also { exit.delete() } }.getOrNull() else null
        val reason = killReason ?: told ?: "el proceso se cerró sin avisar (memoria o el sistema)"
        killReason = null
        val (count, warn) = restarts.record(SystemClock.elapsedRealtime())
        AwLog.w(TAG, "El proceso de Node terminó y Android lo reinicia: $reason (van $count en 10 min).")
        if (warn) logged("GatewayService") { Notifier.serviceRestarting(count) }
    }

    /** Apenas vuelve la red, el gateway no espera su próximo reintento (puede faltar hasta un minuto). */
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch {
                delay(1000)   // que la red recién aparecida termine de levantar
                // Se avisa siempre: el estado que tiene la app puede estar atrasado y el gateway decide si hace algo
                runCatching { GatewayClient.post("/reconnect-now") }   // esperable: el gateway puede estar arrancando
            }
        }
    }
    private var watchingNetwork = false

    override fun onCreate() {
        super.onCreate()
        startForeground(
            NOTIFICATION_ID, buildNotification("Conectando…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        // Al iniciar: el globo del ícono se recalcula desde lo realmente sin leer
        scope.launch { logged("GatewayService") { Db.recomputeUnread(); Notifier.sync() } }
        runCatching { webhook.start() }.onFailure { AwLog.e(TAG, "No se pudo abrir el webhook", it) }
        bindNode()
        running = this
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        logged("GatewayService") {
            registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
            watchingScreen = true
        }
        applyPower()
        logged("GatewayService") {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
            watchingNetwork = true
        }
        scope.launch { watchdog() }
        scope.launch { backgroundTasks() }
        // Widget «Sin leer»: se actualiza cuando se calma el flujo de cambios (el delay en collectLatest hace de debounce)
        scope.launch { Db.changes.collectLatest { delay(1500); UnreadWidget.refresh(applicationContext) } }
        // Mantenimiento: limpieza automática de multimedia (si está activada) y poda de miniaturas y previews viejos
        scope.launch {
            delay(60_000)
            logged("GatewayService") { MediaCleanup.runAutoIfDue() }
            logged("GatewayService") { Thumbs.prune() }
            logged("GatewayService") { LinkPreviews.prune() }
        }
        scope.launch {
            AppState.connection.collectLatest { c ->
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(c.label))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_APPLY_SETTINGS -> applyPower()
            ACTION_POWER_ALARM -> onPowerAlarm()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (running === this) running = null
        if (watchingNetwork) logged("GatewayService") { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        scope.cancel()
        webhook.stop()
        if (bound) runCatching { unbindService(connection) }   // esperable: el servicio ya se había desvinculado
        if (watchingScreen) logged("GatewayService") { unregisterReceiver(screen) }
        logged("GatewayService") { alarmManager().cancel(alarmIntent()) }
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun bindNode() {
        val i = Intent(this, NodeService::class.java).putExtra(NodeService.EXTRA_TOKEN, Prefs.token)
        bound = bindService(i, connection, BIND_AUTO_CREATE or BIND_IMPORTANT)
    }

    private fun rebindNode() {
        if (bound) runCatching { unbindService(connection) }   // esperable: el servicio ya se había desvinculado
        bound = false
        bindNode()
    }

    private fun alarmManager() = getSystemService(AlarmManager::class.java)

    private fun alarmIntent() = PendingIntent.getBroadcast(
        this, 7, Intent(this, PowerAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Aplica el modo de batería: el wakelock (según la pantalla) y el despertador de «Equilibrado». */
    private fun applyPower() {
        applyWakeLock()
        logged("GatewayService") {
            if (Power.usesAlarm(Prefs.powerMode)) scheduleAlarm() else alarmManager().cancel(alarmIntent())
        }
    }

    private fun scheduleAlarm() {
        val am = alarmManager()
        val at = SystemClock.elapsedRealtime() + Power.ALARM_EVERY_MS
        // Sin el permiso de alarmas exactas (Android 12+) se usa la inexacta, que también despierta en reposo
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent())
        else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent())
    }

    fun onPowerAlarm() {
        scope.launch { powerBurst() }
    }

    /** Llegó el despertador (el receptor ya retiene el procesador 20 segundos): se revisa la conexión y se agenda el próximo. */
    private suspend fun powerBurst() {
        if (Prefs.powerMode != PowerMode.Balanced) return
        wake.trySend(Unit)
        if (AppState.connection.value.status != "connected") logged("GatewayService") { GatewayClient.post("/reconnect-now") }
        applyPower()
    }

    private fun applyWakeLock() {
        if (Power.holdsWakeLock(Prefs.powerMode, screenOn)) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "advancedwhatsapp:conexion")
                    .apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) wakeLock?.acquire()
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
        }
    }

    /** Refresca el estado y, si el gateway dejó de responder, mata su proceso para que se reinicie. */
    private suspend fun watchdog() {
        var failures = 0
        delay(3000)
        while (true) {
            try {
                val st = GatewayClient.get("/status")
                failures = 0
                val qr = if (st.optBoolean("has_qr")) logged("GatewayService") { GatewayClient.get("/qr") }.getOrNull() else null
                st.put("qr_data_url", qr?.optString("qr_data_url"))
                AppState.updateConnection(st)
            } catch (e: Exception) {
                failures++
                AppState.markGatewayDown()
                if (failures >= WATCHDOG_MAX_FAILURES) {
                    failures = 0
                    killNode()
                }
            }
            val st = AppState.connection.value.status
            withTimeoutOrNull(Power.watchdogDelay(st, screenOn)) { wake.receive() }
        }
    }

    /** Cada minuto: sincroniza con la PC (si está activada) y hace la copia automática cuando toca. */
    private suspend fun backgroundTasks() {
        delay(45_000)
        while (true) {
            logged("GatewayService") { com.advancedwhatsapp.app.data.Sync.tick() }
            logged("GatewayService") { com.advancedwhatsapp.app.data.Backup.autoTick() }
            logged("GatewayService") { Notifier.refreshShareTargets() }
            logged("GatewayService") { com.advancedwhatsapp.app.data.GroupAvatars.tick(this@GatewayService) }
            delay(60_000)
        }
    }

    private fun killNode() {
        val pid = logged("GatewayService") { File(App.dataDir, NodeService.PID_FILE).readText().trim().toInt() }.getOrNull() ?: return
        if (!File("/proc/$pid").exists()) {
            AwLog.w(TAG, "El gateway no responde y su proceso no está; se vuelve a pedir.")
            rebindNode()
            return
        }
        AwLog.w(TAG, "El gateway no responde; se reinicia el proceso $pid.")
        killReason = "no respondía"
        Process.killProcess(pid)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, App.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Notifier.ACCENT)
            .setContentTitle("Advanced WhatsApp")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val ACTION_APPLY_SETTINGS = "aplicar_ajustes"
        const val ACTION_POWER_ALARM = "despertador"

        /** El servicio en marcha (para que el despertador no tenga que arrancarlo de nuevo desde segundo plano). */
        @Volatile var running: GatewayService? = null
        private const val NOTIFICATION_ID = 1
        private const val WATCHDOG_MAX_FAILURES = 15
        private const val TAG = "GatewayService"

        fun start(c: Context, action: String? = null) {
            c.startForegroundService(Intent(c, GatewayService::class.java).setAction(action))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GatewayService.start(context)
        val installing = Prefs.updateInstalling
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && installing == BuildConfig.VERSION_NAME) {
            Prefs.updateInstalling = ""
            logged("BootReceiver") { Notifier.updated(installing) }
        }
    }
}
