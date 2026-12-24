package com.krakenai.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

private val Background = Color(0xFF050B14)
private val SurfaceDark = Color(0xFF0B1928)
private val Cyan = Color(0xFF27D8F2)
private val Muted = Color(0xFF91A9BC)
private val Green = Color(0xFF55E6A5)
private val Red = Color(0xFFFF657A)

data class MarketData(
    val price: Double, val rsi: Double, val ema20: Double, val ema50: Double,
    val ema200: Double, val macd: Double, val upper: Double, val lower: Double,
    val signal: String
)

object KrakenApi {
    suspend fun fetch(): MarketData = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.kraken.com/0/public/OHLC?pair=XBTUSD&interval=60").openConnection() as HttpURLConnection)
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        try {
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val errors = json.getJSONArray("error")
            check(errors.length() == 0) { errors.toString() }
            val result = json.getJSONObject("result")
            val pairKey = result.keys().asSequence().first { it != "last" }
            val candles = result.getJSONArray(pairKey)
            val closes = (0 until candles.length()).map { candles.getJSONArray(it).getDouble(4) }
            require(closes.size >= 30) { "Storico Kraken insufficiente" }
            val price = closes.last()
            val rsi = rsi(closes, 14)
            val e20 = ema(closes, 20)
            val e50 = ema(closes, 50)
            val e200 = ema(closes, 200)
            val macd = ema(closes, 12) - ema(closes, 26)
            val last20 = closes.takeLast(20)
            val avg = last20.average()
            val sd = sqrt(last20.map { (it - avg) * (it - avg) }.average())
            val upper = avg + 2 * sd
            val lower = avg - 2 * sd
            val signal = when {
                rsi < 30 && price > e20 && macd > 0 -> "POSSIBILE COMPRA"
                rsi > 70 && price < e20 && macd < 0 -> "POSSIBILE VENDI"
                else -> "ATTENDI"
            }
            MarketData(price, rsi, e20, e50, e200, macd, upper, lower, signal)
        } finally { conn.disconnect() }
    }

    private fun ema(values: List<Double>, period: Int): Double {
        val slice = values.takeLast(period.coerceAtMost(values.size))
        val alpha = 2.0 / (slice.size + 1.0)
        return slice.drop(1).fold(slice.first()) { acc, value -> alpha * value + (1 - alpha) * acc }
    }

    private fun rsi(values: List<Double>, period: Int): Double {
        val changes = values.takeLast(period + 1).zipWithNext { a, b -> b - a }
        val gain = changes.filter { it > 0 }.sum() / period
        val loss = -changes.filter { it < 0 }.sum() / period
        if (loss == 0.0) return 100.0
        val rs = gain / loss
        return 100.0 - 100.0 / (1.0 + rs)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { KrakenDashboard() }
    }
}

@Composable
fun KrakenDashboard() {
    var data by remember { mutableStateOf<MarketData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshToken) {
        loading = true
        error = null
        try { data = KrakenApi.fetch() }
        catch (e: Exception) { error = e.message ?: "Connessione a Kraken non riuscita" }
        finally { loading = false }
    }

    Column(
        Modifier.fillMaxSize().background(Background).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("KRAKEN AI", color = Cyan, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("BITCOIN TRADING INTELLIGENCE  •  BTC/USD", color = Muted, fontSize = 11.sp)
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PREZZO BITCOIN", color = Muted, fontSize = 12.sp)
                Text(data?.let { "$" + "%,.2f".format(it.price) } ?: "—", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text("Dati pubblici Kraken • candele 1 ora", color = Muted, fontSize = 11.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SEGNALE TECNICO", color = Muted, fontSize = 12.sp)
                val signal = data?.signal ?: "IN ATTESA DEI DATI"
                Text(signal, color = when (signal) { "POSSIBILE COMPRA" -> Green; "POSSIBILE VENDI" -> Red; else -> Cyan }, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Regole quantitative semplici: non sono previsioni garantite.", color = Muted, fontSize = 11.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("INDICATORI", color = Cyan, fontWeight = FontWeight.Bold)
                Metric("RSI 14", data?.let { "%.2f".format(it.rsi) } ?: "—")
                Metric("EMA 20", data?.let { "$" + "%,.2f".format(it.ema20) } ?: "—")
                Metric("EMA 50", data?.let { "$" + "%,.2f".format(it.ema50) } ?: "—")
                Metric("EMA 200", data?.let { "$" + "%,.2f".format(it.ema200) } ?: "—")
                Metric("MACD", data?.let { "%.2f".format(it.macd) } ?: "—")
                Metric("Bollinger superiore", data?.let { "$" + "%,.2f".format(it.upper) } ?: "—")
                Metric("Bollinger inferiore", data?.let { "$" + "%,.2f".format(it.lower) } ?: "—")
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("TRADING SIMULATO", color = Cyan, fontWeight = FontWeight.Bold)
                Text("Modalità iniziale: solo monitoraggio. Nessun ordine reale viene inviato.", color = Color.White)
                Text("Il portafoglio virtuale con ordini, commissioni, stop-loss, take-profit e storico verrà aggiunto e testato nella fase successiva.", color = Muted, fontSize = 11.sp)
            }
        }
        if (loading) CircularProgressIndicator(color = Cyan, modifier = Modifier.align(Alignment.CenterHorizontally))
        error?.let { Text("Errore: $it", color = Red, fontSize = 12.sp) }
        Button(onClick = { refreshToken++ }, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Background)) {
            Text("AGGIORNA DATI", fontWeight = FontWeight.Bold)
        }
        Text("Questa versione aggiorna i dati all'apertura e su richiesta. Il monitoraggio in background sarà configurato nella prossima fase.", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}
