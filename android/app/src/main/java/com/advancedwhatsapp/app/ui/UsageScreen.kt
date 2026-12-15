package com.advancedwhatsapp.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advancedwhatsapp.app.ai.AiUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private fun money(v: Double) = "US$ " + String.format(Locale.US, if (v >= 1) "%.2f" else "%.4f", v)

private fun summaryLine(g: AiUsage.Group): String {
    val parts = mutableListOf("${g.calls} llamada${if (g.calls == 1) "" else "s"}")
    if (g.failed > 0) parts += "${g.failed} fallida${if (g.failed == 1) "" else "s"}"
    parts += "${g.tokensIn + g.tokensOut} tokens"
    if (g.unpriced < g.calls) parts += money(g.cost)
    if (g.unpriced > 0) parts += "${g.unpriced} sin precio"
    return parts.joinToString(" · ")
}

/** Ajustes › Inteligencia artificial › «Uso y costo de la IA»: hoy o el mes, por función y proveedor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageScreen(onBack: () -> Unit) {
    var month by rememberSaveable { mutableStateOf(false) }
    var calls by remember { mutableStateOf<List<AiUsage.Call>?>(null) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var saved by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val inputs = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(month, saved) {
        val today = LocalDate.now()
        val since = (if (month) today.withDayOfMonth(1) else today).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        calls = withContext(Dispatchers.IO) { AiUsage.calls(since) }
        models = withContext(Dispatchers.IO) { AiUsage.modelsSeen() }
        val prices = AiUsage.prices()
        models.forEach { m ->
            val price = prices[m.lowercase()]
            inputs.getOrPut("$m|in") { price?.first?.toString().orEmpty() }
            inputs.getOrPut("$m|out") { price?.second?.toString().orEmpty() }
        }
    }

    Scaffold(
        containerColor = C.panel,
        topBar = {
            TopAppBar(
                title = { Text("Uso de IA") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !month, onClick = { month = false }, label = { Text("Hoy") })
                FilterChip(selected = month, onClick = { month = true }, label = { Text("Este mes") })
            }
            val rows = calls ?: return@Column
            if (rows.isEmpty()) {
                Text("Todavía no se usó la IA en este período.", color = C.text2, fontSize = 14.sp)
            } else {
                val total = AiUsage.summarize(rows) { "" }.first()
                Text(
                    if (total.unpriced == total.calls) "Costo: sin precios cargados" else "Costo estimado: ${money(total.cost)}",
                    color = C.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(summaryLine(total), color = C.text2, fontSize = 13.sp)
                UsageGroup("Por función", AiUsage.summarize(rows) { it.function }) { AiUsage.FUNCTIONS[it] ?: it }
                UsageGroup("Por proveedor", AiUsage.summarize(rows) { it.provider }) { it }
                UsageGroup("Por modelo", AiUsage.summarize(rows) { it.model }) { it }
            }
            if (models.isNotEmpty()) {
                Text("Precios (US$ por millón de tokens)", color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                Text("Copialos de la página de cada proveedor. Se guardan en el celular y recalculan lo ya anotado.", color = C.text3, fontSize = 12.sp)
                models.forEach { m ->
                    Text(m, color = C.text, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("in" to "Entrada", "out" to "Salida").forEach { (side, label) ->
                            OutlinedTextField(
                                value = inputs["$m|$side"].orEmpty(), onValueChange = { inputs["$m|$side"] = it },
                                label = { Text(label) }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                        }
                    }
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), onClick = {
                    fun number(key: String) = inputs[key]?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it >= 0 }
                    val table = AiUsage.prices().toMutableMap()
                    models.forEach { m ->
                        val input = number("$m|in")
                        val output = number("$m|out")
                        if (input != null && output != null) table[m.lowercase()] = input to output
                    }
                    scope.launch {
                        withContext(Dispatchers.IO) { AiUsage.savePrices(table) }
                        saved++
                        toast(context, "Precios guardados.")
                    }
                }) { Text("Guardar precios") }
            }
        }
    }
}

@Composable
private fun UsageGroup(title: String, groups: List<AiUsage.Group>, name: (String) -> String) {
    Text(title, color = C.ember, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
    groups.forEach { g ->
        Column(Modifier.fillMaxWidth()) {
            Text(name(g.key), color = C.text, fontSize = 14.sp)
            Text(summaryLine(g), color = C.text2, fontSize = 12.sp)
        }
    }
}
