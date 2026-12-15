package com.advancedwhatsapp.app.ui

import com.advancedwhatsapp.app.data.logged
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.data.Downloads
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Paleta de la app de escritorio (app/ui/theme.py): azul oscuro con detalles celestes. */
object C {
    // Paleta azul, la misma de la PC (app/ui/theme.py)
    val rail = Color(0xFF0B1220)
    val panel = Color(0xFF0F1828)
    val surface = Color(0xFF152035)
    val raised = Color(0xFF1B2942)
    val border = Color(0xFF25365A)
    val chatBg = Color(0xFF0A111D)
    val bubbleIn = Color(0xFF1A2740)
    val bubbleOut = Color(0xFF1B4A86)
    val text = Color(0xFFE4EAF3)
    val text2 = Color(0xFF8EA0BA)
    val text3 = Color(0xFF65789A)
    val accent = Color(0xFF3B8BEB)
    val accentDim = Color(0xFF152B4D)
    val onAccent = Color(0xFF06101F)
    val ember = Color(0xFF38C6F4)
    val emberHi = Color(0xFF8FDCFF)   // celeste claro: se lee sobre el globo azul
    val accentHi = Color(0xFF5EA3F5)  // nombres dentro de los globos
    val read = Color(0xFF53BDEB)      // tildes de leído
    val emberDim = Color(0xFF0F2D44)
    val link = Color(0xFF6CC4FF)
    val danger = Color(0xFFE5534B)
    val warn = Color(0xFFD9A33A)
}

/**
 * Botón de acción dentro de una burbuja (Abrir, Descargar, Transcribir…): píldora con fondo, borde e ícono,
 * para que se lea como botón y no como un link. [primary] lo pinta con el azul de la app.
 */
@Composable
fun BubbleButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(50)
    val fg = when {
        !enabled -> C.text3
        primary -> C.onAccent
        else -> C.text
    }
    androidx.compose.foundation.layout.Row(
        modifier
            .heightIn(min = 34.dp)
            .clip(shape)
            .background(if (primary) C.accent else Color(0x22FFFFFF), shape)
            .then(if (primary) Modifier else Modifier.border(1.dp, Color(0x33FFFFFF), shape))
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        if (busy) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = fg, strokeWidth = 2.dp)
        } else if (icon != null) {
            androidx.compose.material3.Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        }
        Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private val colors = darkColorScheme(
    primary = C.accent, onPrimary = C.onAccent, primaryContainer = C.accentDim, onPrimaryContainer = C.text,
    secondary = C.ember, onSecondary = C.onAccent, secondaryContainer = C.emberDim, onSecondaryContainer = C.text,
    background = C.panel, onBackground = C.text, surface = C.surface, onSurface = C.text,
    surfaceVariant = C.raised, onSurfaceVariant = C.text2, outline = C.border, outlineVariant = C.border,
    error = C.danger, surfaceContainer = C.surface, surfaceContainerHigh = C.raised, surfaceContainerHighest = C.raised,
    surfaceContainerLow = C.panel,
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, content = content)

@Composable
fun Avatar(name: String, path: String?, size: Dp = 48.dp) {
    val file = path?.let { File(it) }?.takeIf { it.exists() }
    if (file != null) {
        AsyncImage(
            model = file, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(C.raised), contentAlignment = Alignment.Center) {
            val initial = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
            Text(initial, color = C.text2, fontWeight = FontWeight.Medium, fontSize = (size.value * 0.4f).sp)
        }
    }
}

fun timeOf(ts: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts * 1000))

/** Hora de una burbuja: con segundos si se activó en Ajustes. */
fun bubbleTime(ts: Long): String =
    if (Prefs.timeSeconds) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts * 1000)) else timeOf(ts)

private fun sameDay(a: Calendar, b: Calendar) =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

private fun isYesterday(c: Calendar) = sameDay(c, Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) })

/** "11:30", "Ayer" o "05/11/26" para la lista de chats. */
fun chatTime(ts: Long): String {
    if (ts <= 0) return ""
    val c = Calendar.getInstance().apply { timeInMillis = ts * 1000 }
    return when {
        sameDay(c, Calendar.getInstance()) -> timeOf(ts)
        isYesterday(c) -> "Ayer"
        else -> SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(Date(ts * 1000))
    }
}

/** Separador de fecha dentro de una conversación. */
fun dayLabel(ts: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ts * 1000 }
    return when {
        sameDay(c, Calendar.getInstance()) -> "Hoy"
        isYesterday(c) -> "Ayer"
        else -> SimpleDateFormat("d 'de' MMMM 'de' yyyy", Locale("es")).format(Date(ts * 1000))
    }
}

fun dayKey(ts: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ts * 1000))

fun toast(c: Context, text: String) = Toast.makeText(c, text, Toast.LENGTH_LONG).show()

/**
 * Abre un archivo recibido o enviado con la app que corresponda, con el MIME según su nombre.
 * Un APK pide el permiso de instalar apps de orígenes desconocidos si todavía no está dado.
 */
fun openFile(c: Context, path: String, name: String? = null) {
    val file = File(path)
    val mime = Downloads.mimeOf(file.name).takeIf { it != "application/octet-stream" }
        ?: name?.let { Downloads.mimeOf(it) } ?: "*/*"
    if (mime == APK_MIME && Build.VERSION.SDK_INT >= 26 && !c.packageManager.canRequestPackageInstalls()) {
        toast(c, "Para instalar esta app, permití instalar desde Advanced WhatsApp y volvé a tocar el archivo.")
        logged("Common") {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
        }
        return
    }
    try {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(i)
    } catch (e: ActivityNotFoundException) {
        toast(c, "No hay ninguna app para abrir este archivo.")
    } catch (e: Exception) {
        toast(c, "No se pudo abrir el archivo: ${e.message}")
    }
}

private const val APK_MIME = "application/vnd.android.package-archive"

/** Selector compacto: un botón con el valor actual que despliega las opciones. */
@Composable
fun Selector(label: String, value: String, options: List<String>, onSelect: (String) -> Unit, display: (String) -> String = { it }) {
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = true }) {
            Text("$label: ${display(value)}", color = C.text, fontSize = 13.sp, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(display(o)) }, onClick = {
                    open = false
                    onSelect(o)
                })
            }
        }
    }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(), singleLine: Boolean = false, minLines: Int = 1) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = modifier, singleLine = singleLine, minLines = minLines)
}
