package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.logged
import com.advancedwhatsapp.app.data.AwLog
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import com.advancedwhatsapp.app.data.Db
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.init(this)
        startLog()
        // El proceso :node no usa base de datos ni canales
        if (isMainProcess()) {
            Db.init(this)
            createChannels()
            // Recordatorios creados desde fechas detectadas: las alarmas se pierden al reiniciar el teléfono
            kotlin.concurrent.thread { logged("App") { com.advancedwhatsapp.app.data.Reminders.rescheduleAll() } }
            startUpdateChecks()
            // Índice de búsqueda: lo anterior se completa de a poco, sin competir con el arranque
            kotlin.concurrent.thread(isDaemon = true, name = "search-index", priority = Thread.MIN_PRIORITY) {
                runCatching { Thread.sleep(8_000) }   // esperable: interrumpir la espera no es un error
                logged("SearchIndex") { Db.fillSearchIndex() }
            }
        }
    }

    /** Registro por día (data/AwLog.kt) y anotado de los errores que tumban la app, en los dos procesos. */
    private fun startLog() {
        val logs = File(App.dataDir, "logs")   // sin «App.», acá «dataDir» es la carpeta raíz de Android
        AwLog.init(logs)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            AwLog.crash("Crash", error)
            previous?.uncaughtException(thread, error)
        }
        if (!isMainProcess()) return
        AwLog.i("App", "Arranca la app ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        kotlin.concurrent.thread(isDaemon = true, name = "log-prune") {
            try {
                AwLog.prune(logs)
            } catch (e: Exception) {
                AwLog.w("App", "No se pudieron borrar los registros viejos: ${e.message}")
            }
        }
    }

    /** Busca versiones nuevas con demora (no frena el arranque) y cada 3 h mientras el proceso viva. */
    private fun startUpdateChecks() {
        kotlin.concurrent.thread(isDaemon = true, name = "update-check") {
            logged("App") { com.advancedwhatsapp.app.data.Updater.restore() }
            runCatching { Thread.sleep(30_000) }   // esperable: interrumpir la espera no es un error
            while (true) {
                logged("App") { com.advancedwhatsapp.app.data.Updater.autoCheck() }
                try { Thread.sleep(com.advancedwhatsapp.app.data.Updater.CHECK_INTERVAL_MS) } catch (e: InterruptedException) { return@thread }
            }
        }
    }

    private fun isMainProcess(): Boolean = getProcessName() == packageName

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_SERVICE, "Conexión", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Aviso fijo mientras la app mantiene la conexión con WhatsApp"
                    setShowBadge(false)
                },
                NotificationChannel(CH_MESSAGES, "Mensajes", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Mensajes nuevos de tus chats individuales, con el texto completo y Responder"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
                NotificationChannel(CH_GROUPS, "Grupos", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Mensajes nuevos de grupos (se activan en Ajustes > Notificaciones)"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
                NotificationChannel(CH_QUIET, "Mensajes silenciosos", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Mensajes que llegan atrasados al reconectar: se muestran sin sonido para no hacer una ráfaga"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
                NotificationChannel(CH_UPDATES, "Actualizaciones", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Avisa cuando hay una versión nueva de la app"
                },
                NotificationChannel(CH_CALLS, "Llamadas", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Avisa de las llamadas; se atienden en la app oficial"
                },
                NotificationChannel(CH_HEALTH, "Problemas del servicio", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Cuando el servicio de WhatsApp falla y se reinicia seguido"
                },
                NotificationChannel(CH_ALERTS, "Borrados y vistas de estados", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Cuando alguien elimina un mensaje que te mandó y cuando ven tus estados (sin sonido)"
                },
            )
        )
    }

    companion object {
        const val CH_SERVICE = "conexion"
        const val CH_MESSAGES = "mensajes"
        const val CH_GROUPS = "mensajes_grupos"
        const val CH_QUIET = "mensajes_silenciosos"
        const val CH_CALLS = "llamadas"
        const val CH_UPDATES = "actualizaciones"
        const val CH_ALERTS = "avisos"
        const val CH_HEALTH = "servicio"
        const val GATEWAY_PORT = 5016
        const val WEBHOOK_PORT = 5015

        lateinit var instance: App
            private set

        /** Carpeta compartida con el gateway (equivale a ~/.magsapp en la PC). */
        val dataDir: File get() = File(instance.filesDir, "data").apply { mkdirs() }
        val mediaDir: File get() = File(dataDir, "media").apply { mkdirs() }
        val sentDir: File get() = File(mediaDir, "enviados").apply { mkdirs() }
        val analysisDir: File get() = File(dataDir, "analisis").apply { mkdirs() }
    }
}
