package com.krakenai.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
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
    val atr: Double, val volume: Double, val signal: String, val chart: List<Double>
)

object KrakenApi {
    suspend fun fetch(): MarketData = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.kraken.com/0/public/OHLC?pair=XBTEUR&interval=60").openConnection() as HttpURLConnection)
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
            val highs = (0 until candles.length()).map { candles.getJSONArray(it).getDouble(2) }
            val lows = (0 until candles.length()).map { candles.getJSONArray(it).getDouble(3) }
            val volumes = (0 until candles.length()).map { candles.getJSONArray(it).getDouble(6) }
            val price = closes.last()
            val rsi = rsi(closes, 14)
            val e20 = ema(closes, 20)
            val e50 = ema(closes, 50)
            val e200 = ema(closes, 200)
            val macd = ema(closes, 12) - ema(closes, 26)
            val last20 = closes.takeLast(20)
            val avg = last20.average()
            val sd = sqrt(last20.map { (it - avg) * (it - avg) }.average())
            val atr = (highs.takeLast(14).zip(lows.takeLast(14)).map { it.first - it.second }).average()
            val signal = when {
                rsi < 30 && price > e20 && macd > 0 -> "POSSIBILE COMPRA"
                rsi > 70 && price < e20 && macd < 0 -> "POSSIBILE VENDI"
                else -> "ATTENDI"
            }
            MarketData(price, rsi, e20, e50, e200, macd, avg + 2 * sd, avg - 2 * sd, atr, volumes.last(), signal, closes.takeLast(48))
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
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val request = PeriodicWorkRequestBuilder<SignalWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("kraken_signal_monitor", ExistingPeriodicWorkPolicy.KEEP, request)
        setContent { KrakenDashboard(this) }
    }
}

@Composable
fun KrakenDashboard(activity: Activity) {
    var data by remember { mutableStateOf<MarketData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableIntStateOf(0) }
    var account by remember { mutableStateOf(SimulationEngine.load(activity)) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var tradeAmountText by remember { mutableStateOf("1,00") }
    val modePrefs = activity.getSharedPreferences("kraken_modes", Activity.MODE_PRIVATE)
    var selectedMode by remember { mutableStateOf(modePrefs.getString("mode", "SIMULAZIONE") ?: "SIMULAZIONE") }

    LaunchedEffect(refreshToken) {
        loading = true
        error = null
        try {
            data = KrakenApi.fetch()
            account = data?.let { SimulationEngine.checkRiskLevels(activity, it.price) } ?: account
        } catch (e: Exception) { error = e.message ?: "Connessione a Kraken non riuscita" }
        finally { loading = false }
    }

    val price = data?.price ?: 0.0
    val equity = account.eur + account.btc * price
    val unrealized = if (account.btc > 0) account.btc * (price - account.averageEntry) else 0.0
    Column(
        Modifier.fillMaxSize().background(Background).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("KRAKEN AI", color = Cyan, fontSize = 30.sp, fontWeight = FontWeight.Black)
        Text("BITCOIN INTELLIGENCE  •  BTC/EUR  •  KRAKEN", color = Muted, fontSize = 11.sp)
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MODALITÀ OPERATIVA", color = Cyan, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { selectedMode = "SIMULAZIONE"; modePrefs.edit().putString("mode", selectedMode).apply() },
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (selectedMode == "SIMULAZIONE") Green else Color(0xFF203449), contentColor = if (selectedMode == "SIMULAZIONE") Background else Color.White)) {
                        Text("SIMULA", fontSize = 10.sp)
                    }
                    Button(onClick = { selectedMode = "ANALISI"; modePrefs.edit().putString("mode", selectedMode).apply() },
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (selectedMode == "ANALISI") Cyan else Color(0xFF203449), contentColor = Background)) {
                        Text("ANALISI AI", fontSize = 10.sp)
                    }
                    Button(onClick = { }, enabled = false, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                        Text("REALE 🔒", fontSize = 10.sp)
                    }
                }
                Text(when (selectedMode) {
                    "ANALISI" -> "Analisi automatica attiva: controlli periodici e notifiche dei nuovi segnali. Nessun acquisto viene eseguito."
                    else -> "Simulazione attiva: puoi provare acquisti e vendite con denaro virtuale."
                }, color = Muted, fontSize = 11.sp)
                Text("Trading reale disattivato e bloccato: questa versione non invia ordini a Kraken.", color = Red, fontSize = 10.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PREZZO BITCOIN", color = Muted, fontSize = 12.sp)
                Text(data?.let { "€" + "%,.2f".format(it.price) } ?: "—", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text("Dati pubblici Kraken • candele 1 ora", color = Muted, fontSize = 11.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ANDAMENTO BTC/EUR", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("48 ORE • 1H", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                PriceChart(data?.chart ?: emptyList())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("48h fa", color = Muted, fontSize = 10.sp)
                    Text("Adesso", color = Muted, fontSize = 10.sp)
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SEGNALE TECNICO", color = Muted, fontSize = 12.sp)
                val signal = data?.signal ?: "IN ATTESA DEI DATI"
                Text(signal, color = when (signal) { "POSSIBILE COMPRA" -> Green; "POSSIBILE VENDI" -> Red; else -> Cyan }, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Segnale indicativo basato su regole tecniche, non una previsione.", color = Muted, fontSize = 11.sp)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("PORTAFOGLIO VIRTUALE", color = Cyan, fontWeight = FontWeight.Bold)
                Metric("Valore totale", "€" + "%,.2f".format(equity))
                Metric("Saldo EUR", "€" + "%,.2f".format(account.usd))
                Metric("Bitcoin", "%.6f BTC".format(account.btc))
                Metric("Profitto non realizzato", "€" + "%,.2f".format(unrealized))
                Metric("Profitto realizzato", "€" + "%,.2f".format(account.realizedPnl))
                Metric("Prezzo medio di carico", if (account.averageEntry > 0) "€" + "%,.2f".format(account.averageEntry) else "—")
                OutlinedTextField(
                    value = tradeAmountText,
                    onValueChange = { value -> tradeAmountText = value.filter { it.isDigit() || it == ',' || it == '.' }.take(12) },
                    label = { Text("Importo in euro (minimo 1 €)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Cyan, unfocusedBorderColor = Muted,
                        focusedLabelColor = Cyan, unfocusedLabelColor = Muted
                    )
                )
                val requestedEur = tradeAmountText.replace(",", ".").toDoubleOrNull() ?: 0.0
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        try {
                            account = SimulationEngine.buy(activity, price, requestedEur)
                            actionMessage = "Acquisto simulato di €" + "%.2f".format(requestedEur) + " completato"
                        } catch (e: Exception) { actionMessage = e.message }
                    }, enabled = selectedMode == "SIMULAZIONE" && price > 0 && requestedEur >= 1.0 && account.usd >= requestedEur,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Background)) { Text("ACQUISTA BTC") }
                    Button(onClick = {
                        try {
                            account = SimulationEngine.sellAmount(activity, price, requestedEur)
                            actionMessage = "Vendita simulata per €" + "%.2f".format(requestedEur) + " completata"
                        } catch (e: Exception) { actionMessage = e.message }
                    }, enabled = selectedMode == "SIMULAZIONE" && price > 0 && requestedEur >= 1.0 && account.btc * price >= requestedEur,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Color.White)) { Text("VENDI IMPORTO") }
                }
                OutlinedButton(onClick = {
                    try { account = SimulationEngine.sellAll(activity, price); actionMessage = "Vendita di tutti i BTC virtuali completata" }
                    catch (e: Exception) { actionMessage = e.message }
                }, enabled = selectedMode == "SIMULAZIONE" && price > 0 && account.btc > 0,
                    modifier = Modifier.fillMaxWidth()) { Text("VENDI TUTTO", color = Red) }
                Text("Commissione simulata 0,26% • saldo virtuale in euro", color = Muted, fontSize = 10.sp)
                actionMessage?.let { Text(it, color = Cyan, fontSize = 12.sp) }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("INDICATORI TECNICI", color = Cyan, fontWeight = FontWeight.Bold)
                Metric("RSI 14", data?.let { "%.2f".format(it.rsi) } ?: "—")
                Metric("EMA 20", data?.let { "€" + "%,.2f".format(it.ema20) } ?: "—")
                Metric("EMA 50", data?.let { "€" + "%,.2f".format(it.ema50) } ?: "—")
                Metric("EMA 200", data?.let { "€" + "%,.2f".format(it.ema200) } ?: "—")
                Metric("MACD", data?.let { "%.2f".format(it.macd) } ?: "—")
                Metric("Bollinger superiore", data?.let { "€" + "%,.2f".format(it.upper) } ?: "—")
                Metric("Bollinger inferiore", data?.let { "€" + "%,.2f".format(it.lower) } ?: "—")
                Metric("ATR 14 (range medio)", data?.let { "€" + "%,.2f".format(it.atr) } ?: "—")
                Metric("Volume ultima candela", data?.let { "%.4f BTC".format(it.volume) } ?: "—")
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("STORICO OPERAZIONI", color = Cyan, fontWeight = FontWeight.Bold)
                if (account.history.isEmpty()) Text("Ancora nessuna operazione simulata.", color = Muted)
                account.history.take(12).forEach { Text("• " + it, color = Color.White, fontSize = 11.sp) }
            }
        }
        if (loading) CircularProgressIndicator(color = Cyan, modifier = Modifier.align(Alignment.CenterHorizontally))
        error?.let { Text("Errore: $it", color = Red, fontSize = 12.sp) }
        Button(onClick = { refreshToken++ }, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Background)) {
            Text("AGGIORNA DATI", fontWeight = FontWeight.Bold)
        }
        Text("Monitoraggio automatico in background: controllo periodico circa ogni 15 minuti (Android può ritardarlo). Solo simulazione, nessun ordine reale.", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun PriceChart(values: List<Double>) {
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        if (values.size < 2) return@Canvas
        val low = values.minOrNull() ?: return@Canvas
        val high = values.maxOrNull() ?: return@Canvas
        val range = (high - low).takeIf { it > 0.0 } ?: 1.0
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = size.width * index / (values.size - 1).toFloat()
            val y = size.height - ((value - low) / range).toFloat() * (size.height - 12f) - 6f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in 1..3) {
            val y = size.height * i / 4f
            drawLine(Color(0xFF203449), androidx.compose.ui.geometry.Offset(0f, y),
                androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1f)
        }
        drawPath(path, color = Cyan, style = Stroke(width = 4f))
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}
