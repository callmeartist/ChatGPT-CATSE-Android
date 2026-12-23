package com.chatgpt.catse

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

private data class Bar(val time: String, val close: Double)
private data class Instrument(val symbol: String, val bars: List<Bar>)
private data class Metrics(
    val aligned: Int,
    val corrESNQ: Double?,
    val corrESYM: Double?,
    val corrNQYM: Double?,
    val area: Double?,
    val leadLag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CatseApp { uri -> readCsv(uri) } }
    }

    private fun readCsv(uri: Uri): Instrument {
        val input = contentResolver.openInputStream(uri) ?: error("Cannot open selected file")
        input.use { stream ->
            val lines = BufferedReader(InputStreamReader(stream)).readLines()
            require(lines.size >= 3) { "CSV must contain a header and at least two data rows." }
            val header = parseCsvLine(lines.first()).map { it.trim().lowercase(Locale.US) }
            fun indexOf(names: List<String>): Int =
                header.indexOfFirst { h -> names.any { h == it || h.replace(" ", "_") == it } }
            val timeIndex = indexOf(listOf("time (utc)", "time_utc", "timestamp", "datetime", "time", "date"))
            val closeIndex = indexOf(listOf("close", "last", "price"))
            require(timeIndex >= 0 && closeIndex >= 0) {
                "Required columns not found. Need a timestamp column and close."
            }
            val bars = lines.drop(1).mapNotNull { line ->
                val cols = parseCsvLine(line)
                if (cols.size <= maxOf(timeIndex, closeIndex)) null
                else {
                    val time = cols[timeIndex].trim()
                    val close = cols[closeIndex].trim().toDoubleOrNull()
                    if (time.isBlank() || close == null || close <= 0.0) null else Bar(time, close)
                }
            }.distinctBy { it.time }.sortedBy { it.time }
            require(bars.size >= 3) { "Not enough valid close-price rows." }
            return Instrument("CSV", bars)
        }
    }
}

private fun parseCsvLine(line: String): List<String> {
    val out = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (c == '"') {
            if (quoted && i + 1 < line.length && line[i + 1] == '"') {
                cell.append('"'); i++
            } else quoted = !quoted
        } else if (c == ',' && !quoted) {
            out.add(cell.toString()); cell.clear()
        } else cell.append(c)
        i++
    }
    out.add(cell.toString())
    return out
}

private fun CatseApp(load: (Uri) -> Instrument) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val files = remember { mutableStateMapOf<String, Instrument>() }
    var message by remember { mutableStateOf("Import one CSV for each market to begin.") }
    var report by remember { mutableStateOf<Metrics?>(null) }
    var busy by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf("ES") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                busy = true
                val instrument = load(uri)
                files[target] = instrument.copy(symbol = target)
                report = null
                message = "$target imported: ${instrument.bars.size} valid close rows."
            } catch (e: Exception) {
                message = e.message ?: "Could not read this CSV."
            } finally { busy = false }
        }
    }

    MaterialTheme {
        Scaffold { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Spacer(Modifier.height(14.dp))
                    Text("CHATGPT CATSE", style = MaterialTheme.typography.headlineMedium)
                    Text("Cross-Asset Temporal Signature Engine", style = MaterialTheme.typography.titleSmall)
                    Text("On-device exploratory research • v0.1.0", style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("1. Import market data", style = MaterialTheme.typography.titleMedium)
                            Text("Select CSV files containing a timestamp and close column. UTC timestamps are strongly recommended.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("ES", "NQ", "YM").forEach { symbol ->
                                    FilterChip(selected = target == symbol, onClick = { target = symbol }, label = { Text(symbol) })
                                }
                            }
                            Button(onClick = { picker.launch(arrayOf("text/*", "application/*", "*/*")) }, enabled = !busy) {
                                Text(if (busy) "Reading…" else "Choose $target CSV")
                            }
                            listOf("ES", "NQ", "YM").forEach { symbol ->
                                val data = files[symbol]
                                Text("$symbol: " + (data?.let { "${it.bars.size} rows • ${it.bars.first().time} → ${it.bars.last().time}" } ?: "not imported"),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                item {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = files.keys.containsAll(listOf("ES", "NQ", "YM")),
                        onClick = {
                            try {
                                report = analyze(files.getValue("ES"), files.getValue("NQ"), files.getValue("YM"))
                                message = "Analysis complete. Interpret results as diagnostics, not trade signals."
                            } catch (e: Exception) { message = e.message ?: "Analysis failed." }
                        }
                    ) { Text("Run CATSE diagnostics") }
                }
                item {
                    Text("2. Research diagnostics", style = MaterialTheme.typography.titleLarge)
                    val m = report
                    if (m == null) {
                        Text("Import all three markets, then run diagnostics.")
                    } else {
                        MetricCard("Aligned timestamps", m.aligned.toString())
                        MetricCard("ES ↔ NQ return correlation", fmt(m.corrESNQ))
                        MetricCard("ES ↔ YM return correlation", fmt(m.corrESYM))
                        MetricCard("NQ ↔ YM return correlation", fmt(m.corrNQYM))
                        MetricCard("Normalized path-area diagnostic", fmt(m.area))
                        MetricCard("Lead/lag scan (±3 bars)", m.leadLag)
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Method notes", style = MaterialTheme.typography.titleMedium)
                            Text("• Returns are close-to-close log returns on the exact timestamp intersection.")
                            Text("• Path area is the mean signed antisymmetric area of cumulative standardized return paths for ES/NQ/YM; it is descriptive, not a forecast.")
                            Text("• Lead/lag is the largest absolute pairwise return correlation over offsets −3…+3; this is not causal evidence.")
                            Text("• This release does not implement a walk-forward predictive model, fees, slippage, or significance tests.")
                        }
                    }
                }
                item {
                    Text("Research integrity", style = MaterialTheme.typography.titleMedium)
                    Text("No metric here proves a tradable edge. Validate hypotheses with out-of-sample walk-forward tests, realistic execution costs, multiple-testing controls, and independent sessions.")
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

private fun fmt(v: Double?): String = v?.let { String.format(Locale.US, "%.4f", it) } ?: "N/A"

private fun analyze(es: Instrument, nq: Instrument, ym: Instrument): Metrics {
    val a = es.bars.associate { it.time to it.close }
    val b = nq.bars.associate { it.time to it.close }
    val c = ym.bars.associate { it.time to it.close }
    val times = a.keys.intersect(b.keys).intersect(c.keys).sorted()
    require(times.size >= 20) { "Only ${times.size} common timestamps. Need at least 20 for diagnostics." }
    val re = mutableListOf<Double>(); val rn = mutableListOf<Double>(); val ry = mutableListOf<Double>()
    for (i in 1 until times.size) {
        val t0 = times[i - 1]; val t1 = times[i]
        re += ln(a.getValue(t1) / a.getValue(t0))
        rn += ln(b.getValue(t1) / b.getValue(t0))
        ry += ln(c.getValue(t1) / c.getValue(t0))
    }
    val area = pathArea(re, rn, ry)
    val pairs = listOf("ES/NQ" to Pair(re, rn), "ES/YM" to Pair(re, ry), "NQ/YM" to Pair(rn, ry))
    var best = "No stable lead/lag"
    var bestAbs = -1.0
    for ((name, p) in pairs) for (lag in -3..3) {
        if (lag == 0) continue
        val x = mutableListOf<Double>(); val y = mutableListOf<Double>()
        for (i in p.first.indices) {
            val j = i + lag
            if (j in p.second.indices) { x += p.first[i]; y += p.second[j] }
        }
        val r = corr(x, y) ?: continue
        if (kotlin.math.abs(r) > bestAbs) {
            bestAbs = kotlin.math.abs(r)
            best = "$name offset $lag bars: ${fmt(r)}"
        }
    }
    return Metrics(times.size, corr(re, rn), corr(re, ry), corr(rn, ry), area, best)
}

private fun corr(x: List<Double>, y: List<Double>): Double? {
    if (x.size != y.size || x.size < 3) return null
    val mx = x.average(); val my = y.average()
    var cov = 0.0; var vx = 0.0; var vy = 0.0
    for (i in x.indices) {
        val dx = x[i] - mx; val dy = y[i] - my
        cov += dx * dy; vx += dx * dx; vy += dy * dy
    }
    val d = sqrt(vx * vy)
    return if (d > 0.0) cov / d else null
}

private fun pathArea(x: List<Double>, y: List<Double>, z: List<Double>): Double? {
    if (x.size != y.size || y.size != z.size || x.size < 3) return null
    fun scale(v: List<Double>): List<Double> {
        val sd = sqrt(v.sumOf { (it - v.average()) * (it - v.average()) } / v.size)
        return if (sd == 0.0) v.map { 0.0 } else v.map { it / sd }
    }
    val sx = scale(x); val sy = scale(y); val sz = scale(z)
    var cx = 0.0; var cy = 0.0; var cz = 0.0
    var signed = 0.0
    for (i in sx.indices) {
        val nx = cx + sx[i]; val ny = cy + sy[i]; val nz = cz + sz[i]
        signed += (cx * ny - cy * nx) + (cy * nz - cz * ny) + (cz * nx - nz * cx)
        cx = nx; cy = ny; cz = nz
    }
    return signed / (2.0 * sx.size)
}
