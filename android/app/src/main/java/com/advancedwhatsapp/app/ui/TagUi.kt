package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.data.Tag
import com.advancedwhatsapp.app.data.Tags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** La forma de un tag (con su letra adentro, si tiene) dibujada en un cuadrado de [size]. */
@Composable
fun TagShape(tag: Tag, size: Dp = 14.dp) {
    TagShapeRaw(tag.shape, Color(tag.color), tag.text, Color(tag.textColor), size)
}

@Composable
private fun TagShapeRaw(shape: String, color: Color, text: String, textColor: Color, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) { drawShape(shape, color) }
        val label = if (shape == "exclaim") "!" else text
        if (label.isNotEmpty()) Text(label, color = textColor, fontSize = (size.value * 0.58f).sp, fontWeight = FontWeight.Bold)
    }
}

private fun polygon(n: Int, w: Float, h: Float, rotate: Double): Path {
    val p = Path()
    for (i in 0 until n) {
        val a = rotate + 2 * PI * i / n
        val x = (w / 2 + cos(a) * w / 2).toFloat()
        val y = (h / 2 + sin(a) * h / 2).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

private fun DrawScope.drawShape(shape: String, color: Color) {
    val w = size.width
    val h = size.height
    when (shape) {
        "square" -> drawRoundRect(color, size = Size(w, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.22f))
        "diamond" -> drawPath(Path().apply { moveTo(w / 2, 0f); lineTo(w, h / 2); lineTo(w / 2, h); lineTo(0f, h / 2); close() }, color)
        "triangle", "alert" -> drawPath(Path().apply { moveTo(w / 2, h * 0.04f); lineTo(w, h * 0.94f); lineTo(0f, h * 0.94f); close() }, color)
        "hexagon" -> drawPath(polygon(6, w, h, 0.0), color)
        "octagon" -> drawPath(polygon(8, w, h, PI / 8), color)
        "star" -> drawPath(Path().apply {
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) 0.5f else 0.22f
                val a = -PI / 2 + PI * i / 5
                val x = w / 2 + (cos(a) * r * w).toFloat()
                val y = h / 2 + (sin(a) * r * h).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }, color)
        "heart" -> drawPath(Path().apply {
            moveTo(w / 2, h * 0.92f)
            cubicTo(-w * 0.15f, h * 0.45f, w * 0.18f, -h * 0.1f, w / 2, h * 0.28f)
            cubicTo(w * 0.82f, -h * 0.1f, w * 1.15f, h * 0.45f, w / 2, h * 0.92f)
            close()
        }, color)
        "house" -> drawPath(Path().apply {
            moveTo(w / 2, 0f); lineTo(w, h * 0.45f); lineTo(w * 0.85f, h * 0.45f); lineTo(w * 0.85f, h); lineTo(w * 0.15f, h)
            lineTo(w * 0.15f, h * 0.45f); lineTo(0f, h * 0.45f); close()
        }, color)
        else -> drawCircle(color, radius = minOf(w, h) / 2, center = Offset(w / 2, h / 2))
    }
}

/** Los tags de un chat, uno al lado del otro (hasta [max]; si hay más, un «+N»). */
@Composable
fun TagRow(tags: List<Tag>, max: Int = 4) {
    if (tags.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        tags.take(max).forEach { TagShape(it, 14.dp) }
        if (tags.size > max) Text("+${tags.size - max}", color = com.advancedwhatsapp.app.ui.C.text3, fontSize = 11.sp)
    }
}

/** Poner y sacar tags de un chat, y crear o borrar tags. */
@Composable
fun TagsDialog(jid: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var all by remember { mutableStateOf(Tags.list()) }
    var mine by remember { mutableStateOf(Tags.forChat(jid).map { it.id }.toSet()) }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Tag?>(null) }
    var confirmDelete by remember { mutableStateOf<Tag?>(null) }
    fun reload() = scope.launch(Dispatchers.IO) {
        val l = Tags.list()
        val m = Tags.forChat(jid).map { it.id }.toSet()
        launch(Dispatchers.Main) { all = l; mine = m; version++ }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
        title = { Text("Tags del chat") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (all.isEmpty()) Text("Todavía no hay tags. Creá uno.", color = com.advancedwhatsapp.app.ui.C.text2)
                all.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch(Dispatchers.IO) { if (t.id in mine) Tags.remove(jid, t.id) else Tags.assign(jid, t.id); reload() }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = t.id in mine, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                        TagShape(t, 20.dp)
                        Text(t.name, modifier = Modifier.padding(start = 10.dp).weight(1f), maxLines = 1)
                        IconButton(onClick = { editing = t }) { Icon(Icons.Default.Edit, "Editar el tag ${t.name}", tint = com.advancedwhatsapp.app.ui.C.text3) }
                        IconButton(onClick = { confirmDelete = t }) { Icon(Icons.Default.Delete, "Borrar el tag ${t.name}", tint = com.advancedwhatsapp.app.ui.C.text3) }
                    }
                }
                TextButton(onClick = { creating = true }) {
                    Icon(Icons.Default.Add, null)
                    Text("Nuevo tag", modifier = Modifier.padding(start = 6.dp))
                }
            }
        },
    )
    editing?.let { t ->
        NewTagDialog(initial = t, onDismiss = { editing = null }) { name, shape, color, text ->
            editing = null
            scope.launch(Dispatchers.IO) { Tags.update(t.id, name, shape, color, text); reload() }
        }
    }
    if (creating) NewTagDialog(onDismiss = { creating = false }) { name, shape, color, text ->
        creating = false
        scope.launch(Dispatchers.IO) {
            val id = Tags.create(name, shape, color, text)
            Tags.assign(jid, id)
            reload()
        }
    }
    confirmDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("¿Borrar «${t.name}»?") },
            text = { Text("Se saca de todos los chats que lo tienen.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; scope.launch(Dispatchers.IO) { Tags.delete(t.id); reload() } }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NewTagDialog(initial: Tag? = null, onDismiss: () -> Unit, onCreate: (String, String, Long, String) -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var text by remember { mutableStateOf(initial?.text.orEmpty()) }
    var shape by remember { mutableStateOf(initial?.shape ?: "circle") }
    var color by remember { mutableStateOf(initial?.color ?: Tags.COLORS[0]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nuevo tag" else "Editar tag") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(text, { text = it.take(2) }, label = { Text("Letra adentro (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Forma", color = com.advancedwhatsapp.app.ui.C.text2, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tags.SHAPES.forEach { (key, label) ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).clickable { shape = key }
                                .border(if (shape == key) 2.dp else 0.dp, com.advancedwhatsapp.app.ui.C.accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { TagShapeRaw(key, Color(color), text, Color.White, 22.dp) }
                    }
                }
                Text("Color", color = com.advancedwhatsapp.app.ui.C.text2, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tags.COLORS.forEach { c ->
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(Color(c)).clickable { color = c }
                                .border(if (color == c) 3.dp else 0.dp, com.advancedwhatsapp.app.ui.C.text, CircleShape),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name, shape, color, text) }) { Text(if (initial == null) "Crear" else "Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
