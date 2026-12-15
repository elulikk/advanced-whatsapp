package com.advancedwhatsapp.app.ai

import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.data.Photos
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * El texto de una foto sin IA ni clave, como el lector de Windows en la PC: lo reconoce el celular con ML Kit
 * (Google Play Services). La foto no sale del teléfono. Sin Play Services la opción no se ofrece.
 */
object LocalOcr {
    private const val MAX_SIDE = 2048

    val available: Boolean by lazy {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(App.instance) == ConnectionResult.SUCCESS
    }

    /** Texto de la imagen («» si no tiene). Bloqueante: nunca desde el hilo principal. */
    fun read(file: File): String {
        val bitmap = Photos.decode(file, MAX_SIDE) ?: throw IllegalStateException("No se pudo abrir la imagen")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            return Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 60, TimeUnit.SECONDS).text.trim()
        } catch (e: ExecutionException) {
            if ((e.cause as? MlKitException)?.errorCode == MlKitException.UNAVAILABLE) {
                throw IllegalStateException("Google todavía está bajando el lector de texto: probá de nuevo en un rato.")
            }
            throw e
        } finally {
            recognizer.close()
        }
    }
}
