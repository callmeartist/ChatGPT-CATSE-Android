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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CatseApp { uri -> readCsv(uri) } }
    }

    private fun readCsv(uri: Uri): CatseInstrument {
        val input = contentResolver.openInputStream(uri) ?: error("Cannot open selected file")
        input.use { stream ->
            val lines = BufferedReader(InputStreamReader(stream)).readLines()
            require(lines.size >= 502) { "CSV needs a header and at least 500 data rows." }
            val header = parseCsvLine(lines.first()).map { it.trim().lowercase(Locale.US) }
            fun indexOf(vararg names: String): Int = header.indexOfFirst { h ->
                names.any { h == it || h.replace(" ", "_") == it.replace(" ", "_") }
            }
            val ti = indexOf("time (utc)", "time_utc", "timestamp", "datetime", "time", "date")
            val oi = indexOf("open")
            val hi = indexOf("high")
            val li = indexOf("low")
            val ci = indexOf("close", "last", "price")
            val vi = indexOf("volume", "vol")
            require(listOf(ti, oi, hi, li, ci, vi).all { it >= 0 }) {
                "Required CSV columns: timestamp, open, high, low, close, volume."
            }
            val bars = lines.drop(1).mapNotNull { line ->
                val c = parseCsvLine(line)
                if (c.size <= listOf(ti,oi,hi,li,ci,vi).max()) null else try {
                    val time=c[ti].trim()
                    val o=c[oi].trim().toDouble(); val h=c[hi].trim().toDouble()
                    val l=c[li].trim().toDouble(); val close=c[ci].trim().toDouble()
                    val volume=c[vi].trim().toDouble()
                    if(time.isBlank() || listOf(o,h,l,close,volume).any{!it.isFinite()} ||
                        o<=0 || h<=0 || l<=0 || close<=0 || volume<0 || h<maxOf(o,close,l) || l>minOf(o,close,h)) null
                    else CatseBar(time,o,h,l,close,volume)
                } catch (_: Exception) { null }
            }.distinctBy { it.time }.sortedBy { it.time }
            require(bars.size >= 500) { "Only ${bars.size} valid rows. At least 500 are required." }
            return CatseInstrument("CSV", bars)
        }
    }
}

private fun parseCsvLine(line: String): List<String> {
    val out=mutableListOf<String>(); val cell=StringBuilder(); var quoted=false; var i=0
    while(i<line.length){val c=line[i];if(c=='"'){if(quoted&&i+1<line.length&&line[i+1]=='"'){cell.append('"');i++}else quoted=!quoted}
        else if(c==','&&!quoted){out.add(cell.toString());cell.clear()}else cell.append(c);i++}
    out.add(cell.toString());return out
}

@Composable
private fun CatseApp(load: (Uri) -> CatseInstrument) {
    val files= remember { mutableStateMapOf<String,CatseInstrument>() }
    var target by remember { mutableStateOf("ES") }
    var message by remember { mutableStateOf("Import your ES, NQ and YM one-minute OHLCV CSV files.") }
    var report by remember { mutableStateOf<CatseReport?>(null) }
    var costText by remember { mutableStateOf("1.0") }
    var busy by remember { mutableStateOf(false) }
    val picker= rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null) try {busy=true;val parsed=load(uri);files[target]=parsed.copy(symbol=target);report=null
            message="$target loaded: ${parsed.bars.size} valid rows."}catch(e:Exception){message=e.message?:"CSV import failed."}finally{busy=false}
    }
    MaterialTheme {
        Scaffold { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                item {
                    Spacer(Modifier.height(12.dp))
                    Text("CHATGPT CATSE",style=MaterialTheme.typography.headlineMedium)
                    Text("Cross-Asset Temporal Signature Engine",style=MaterialTheme.typography.titleSmall)
                    Text("CATSE v2.0 • On-device quantitative research",style=MaterialTheme.typography.bodySmall)
                }
                item {
                    Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("1. Import synchronized market data",style=MaterialTheme.typography.titleMedium)
                        Text("Use ES, NQ and YM 1-minute CSVs with timestamp, open, high, low, close and volume. UTC ISO timestamps are recommended.")
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("ES","NQ","YM").forEach{FilterChip(selected=target==it,onClick={target=it},label={Text(it)})}}
                        Button(onClick={picker.launch(arrayOf("text/*","application/*","*/*"))},enabled=!busy){Text(if(busy)"Reading…" else "Choose $target CSV")}
                        listOf("ES","NQ","YM").forEach{s->Text("$s: "+(files[s]?.let{"${it.bars.size} rows • ${it.bars.first().time} → ${it.bars.last().time}"}?:"not imported"),style=MaterialTheme.typography.bodySmall)}
                        Text(message,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodySmall)
                    }}
                }
                item {
                    Card(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("2. Validation settings",style=MaterialTheme.typography.titleMedium)
                        OutlinedTextField(value=costText,onValueChange={costText=it},label={Text("Round-trip cost (basis points)")},singleLine=true)
                        Text("Default is 1.0 bp. Change this to reflect your own commission, spread and slippage assumptions.")
                        Button(modifier=Modifier.fillMaxWidth(),enabled=files.keys.containsAll(listOf("ES","NQ","YM"))&&!busy,onClick={
                            try {val cost=costText.toDouble();report=CatseEngine.analyze(files.getValue("ES"),files.getValue("NQ"),files.getValue("YM"),cost);message="CATSE v2 research run completed."}
                            catch(e:Exception){message=e.message?:"Analysis failed."}
                        }){Text("Run CATSE v2 research")}
                    }}
                }
                val r=report
                if(r!=null){
                    item{SectionCard("3. Data and cross-market diagnostics"){
                        Metric("Aligned bars",r.alignedBars.toString());Metric("Sample", "${r.start} → ${r.end}")
                        Metric("Return correlation",r.returnCorrelation);Metric("30-bar normalized path area",r.pathSignature)
                        Metric("Lead/lag scan (±5 bars)",r.leadLag);Metric("Wasserstein return distance",r.wasserstein)
                        Metric("Extreme-event clustering",r.eventClustering);Metric("SMT-proxy divergence events",r.smtEvents.toString());Metric("Volatility regime split",r.volatilityRegimes)
                    }}
                    item{Text("4. Out-of-sample predictive comparison",style=MaterialTheme.typography.titleLarge)}
                    items(r.horizons){h->SectionCard("${h.horizon}-minute NQ direction"){
                        Metric("Test observations",h.testN.toString())
                        Metric("Baseline AUC",fmt(h.baselineAuc)+"  •  95% block-bootstrap CI ${h.baselineAucCi}")
                        Metric("CATSE AUC",fmt(h.catseAuc)+"  •  95% block-bootstrap CI ${h.catseAucCi}")
                        Metric("Baseline / CATSE Brier", "${fmt(h.baselineBrier)} / ${fmt(h.catseBrier)}")
                        Metric("Baseline / CATSE accuracy", "${fmt(h.baselineAccuracy)} / ${fmt(h.catseAccuracy)}")
                        Metric("Baseline / CATSE net return", "${fmt(h.baselineNetReturnBps)} / ${fmt(h.catseNetReturnBps)} bp per forecast")
                        Metric("CATSE label-permutation p-value / BH q-value", "${fmt(h.permutationP)} / ${fmt(h.fdrQ)}")
                    }}
                    item{SectionCard("5. Research limitations and integrity"){r.warnings.forEach{Text("• $it",style=MaterialTheme.typography.bodySmall)}}}
                } else {
                    item{SectionCard("CATSE v2 modules"){Text("Path signatures (levels 1–3), antisymmetric cross-asset areas, temporal lead/lag, Wasserstein distance, event clustering, SMT-proxy features, baseline-vs-enhanced logistic models, chronological purged holdout, block-bootstrap intervals and label-permutation checks.")}}
                }
                item{Text("Research tool only. No trade execution or live signals. A positive AUC or backtest result is not evidence of a durable profitable edge.",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.height(24.dp))}
            }
        }
    }
}
@Composable private fun SectionCard(title:String,content:@Composable ColumnScope.()->Unit){Card(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){Text(title,style=MaterialTheme.typography.titleMedium);content()}}}
@Composable private fun Metric(label:String,value:String){Column{Text(label,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.secondary);Text(value,style=MaterialTheme.typography.bodyLarge)}}
private fun fmt(v:Double?)=v?.let{String.format(Locale.US,"%.4f",it)}?:"N/A"
