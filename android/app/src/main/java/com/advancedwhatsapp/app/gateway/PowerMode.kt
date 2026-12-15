package com.advancedwhatsapp.app.gateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

/** Cuánta batería se gasta para que los mensajes lleguen al instante (Ajustes › Conexión). */
enum class PowerMode(val key: String, val label: String, val about: String) {
    Instant(
        "instantaneo", "Instantáneo",
        "Mantiene el procesador despierto siempre: los mensajes llegan al instante, aunque la pantalla esté apagada y el celu quieto. " +
            "A cambio es lo que más batería gasta.",
    ),
    Balanced(
        "equilibrado", "Equilibrado",
        "Con la pantalla apagada deja dormir el procesador y lo despierta unos 20 segundos cada 5 minutos para revisar la conexión. " +
            "Gasta bastante menos, pero con el celu quieto y sin cargar un mensaje puede demorar unos minutos.",
    ),
    Saver(
        "ahorro", "Ahorro",
        "No mantiene nunca el procesador despierto: es lo que menos batería gasta. Con la pantalla apagada Android puede demorar la " +
            "conexión bastante tiempo y los mensajes se ponen al día cuando prendés la pantalla.",
    ),
}

/** Reglas de cada modo (puras, para probarlas). */
object Power {
    const val ALARM_EVERY_MS = 5 * 60_000L
    const val BURST_MS = 20_000L
    const val WATCHDOG_MS = 30_000L
    const val WATCHDOG_SCREEN_OFF_MS = 120_000L
    const val WATCHDOG_RETRY_MS = 4_000L

    /** El modo guardado; sin guardar vale el de siempre: «Instantáneo», o «Ahorro» si había apagado el ajuste viejo. */
    fun resolve(stored: String?, legacyKeepCpu: Boolean): PowerMode =
        PowerMode.entries.firstOrNull { it.key == stored } ?: if (legacyKeepCpu) PowerMode.Instant else PowerMode.Saver

    fun holdsWakeLock(mode: PowerMode, screenOn: Boolean) = mode == PowerMode.Instant || (mode == PowerMode.Balanced && screenOn)

    fun usesAlarm(mode: PowerMode) = mode == PowerMode.Balanced

    /** Cada cuánto el vigilante pregunta al gateway cómo está: seguido si no está conectado, y más espaciado con la pantalla apagada. */
    fun watchdogDelay(status: String, screenOn: Boolean): Long = when {
        status == "connected" -> if (screenOn) WATCHDOG_MS else WATCHDOG_SCREEN_OFF_MS
        status == "paused" -> WATCHDOG_MS
        else -> WATCHDOG_RETRY_MS
    }
}

/** El despertador del modo «Equilibrado»: avisa al servicio para que revise la conexión. */
class PowerAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // El procesador despierta con la alarma: se lo retiene ya, antes de que el servicio llegue a tomar su turno
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "advancedwhatsapp:alarma").acquire(Power.BURST_MS)
        val service = GatewayService.running
        if (service != null) service.onPowerAlarm() else GatewayService.start(context, GatewayService.ACTION_POWER_ALARM)
    }
}
