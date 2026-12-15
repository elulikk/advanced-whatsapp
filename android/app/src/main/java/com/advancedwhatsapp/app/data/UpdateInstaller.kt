package com.advancedwhatsapp.app.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File

/**
 * Instala el APK bajado con una sesión de PackageInstaller: el resultado vuelve a [Result] y se puede explicar qué
 * pasó. Desde Android 12, cuando la app ya se actualizó una vez así, no pide confirmación.
 */
object UpdateInstaller {
    private const val ACTION = "com.advancedwhatsapp.app.UPDATE_RESULT"

    fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        installer.mySessions.forEach { s -> logged("Updater") { installer.abandonSession(s.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                    session.fsync(out)
                }
                // Mutable: el sistema le agrega el estado. El intent es explícito y el receptor no está exportado.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val result = Intent(c, Result::class.java).setAction(ACTION)
                session.commit(PendingIntent.getBroadcast(c, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            logged("Updater") { installer.abandonSession(id) }
            throw e
        }
    }

    private const val PLAY_PROTECT = "Apagá un rato «Analizar apps con Play Protect» (en Play Store) y volvé a tocar " +
        "«Actualizar», o instalala por cable desde la PC con INSTALAR_EN_CELULAR.bat."

    /** Qué decirle al usuario cuando Android no instala. */
    fun failureText(status: Int, detail: String): String = when {
        status == PackageInstaller.STATUS_FAILURE_BLOCKED || "VERIFICATION" in detail.uppercase() ->
            "Google Play Protect bloqueó la instalación. $PLAY_PROTECT"
        status == PackageInstaller.STATUS_FAILURE_ABORTED -> "La instalación no se completó. Si la frenó Google: $PLAY_PROTECT"
        status == PackageInstaller.STATUS_FAILURE_STORAGE -> "No hay lugar en el celular para instalarla."
        status == PackageInstaller.STATUS_FAILURE_CONFLICT ->
            "La firma no coincide con la app instalada: instalala por cable desde la PC con INSTALAR_EN_CELULAR.bat."
        status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Esta versión no es compatible con este celular."
        status == PackageInstaller.STATUS_FAILURE_INVALID -> "El archivo bajado no sirve; tocá «Actualizar» para bajarlo de nuevo."
        else -> "Android no pudo instalarla ($status $detail)."
    }

    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                    Updater.message = "Confirmá la instalación en la pantalla del sistema."
                    logged("Updater") { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                PackageInstaller.STATUS_SUCCESS -> Updater.message = ""
                else -> {
                    AwLog.w("Updater", "No se instaló: $status $detail")
                    if (status == PackageInstaller.STATUS_FAILURE_INVALID) Updater.discardDownload()
                    Updater.message = failureText(status, detail)
                }
            }
        }
    }
}
