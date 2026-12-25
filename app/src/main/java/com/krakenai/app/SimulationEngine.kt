package com.krakenai.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SimAccount(
    val eur: Double,
    val btc: Double,
    val averageEntry: Double,
    val realizedPnl: Double,
    val history: List<String>,
    val lastAction: String
) {
    val equity: Double get() = eur
}

object SimulationEngine {
    private const val PREFS = "kraken_virtual_portfolio"
    private const val STARTING_EUR = 1000.0
    private const val FEE_RATE = 0.0026

    fun load(context: Context): SimAccount {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = p.getString("history", "[]") ?: "[]"
        val historyJson = JSONArray(raw)
        val history = (0 until historyJson.length()).map { historyJson.getString(it) }
        return SimAccount(
            eur = p.getFloat("eur", p.getFloat("usd", STARTING_EUR.toFloat())).toDouble(),
            btc = p.getFloat("btc", 0f).toDouble(),
            averageEntry = p.getFloat("entry", 0f).toDouble(),
            realizedPnl = p.getFloat("pnl", 0f).toDouble(),
            history = history,
            lastAction = p.getString("last_action", "Nessuna operazione") ?: "Nessuna operazione"
        )
    }

    fun buy(context: Context, price: Double, amountEur: Double = 1.0): SimAccount {
        require(price > 0 && amountEur >= 1.0) { "L’acquisto minimo è 1 €" }
        val a = load(context)
        require(a.eur >= amountEur) { "Saldo virtuale insufficiente" }
        val fee = amountEur * FEE_RATE
        val bought = (amountEur - fee) / price
        val newBtc = a.btc + bought
        val newEntry = if (newBtc == 0.0) 0.0 else ((a.btc * a.averageEntry) + (bought * price)) / newBtc
        val msg = "ACQUISTO simulato: ${"%.6f".format(bought)} BTC a €${"%.2f".format(price)} • commissione €${"%.2f".format(fee)}"
        return save(context, a.copy(eur = a.eur - amountEur, btc = newBtc, averageEntry = newEntry,
            history = (listOf(msg) + a.history).take(100), lastAction = msg))
    }

    fun sellAmount(context: Context, price: Double, amountEur: Double): SimAccount {
        require(price > 0 && amountEur >= 1.0) { "La vendita minima è 1 €" }
        val a = load(context)
        require(a.btc > 0) { "Non ci sono BTC virtuali da vendere" }
        val gross = amountEur.coerceAtMost(a.btc * price)
        val soldBtc = gross / price
        val fee = gross * FEE_RATE
        val net = gross - fee
        val pnl = net - (soldBtc * a.averageEntry)
        val remainingBtc = (a.btc - soldBtc).coerceAtLeast(0.0)
        val msg = "VENDITA simulata: €" + "%.2f".format(net) + " • " + "%.8f".format(soldBtc) + " BTC • risultato €" + "%.2f".format(pnl)
        return save(context, a.copy(eur = a.eur + net, btc = remainingBtc,
            averageEntry = if (remainingBtc < 1e-10) 0.0 else a.averageEntry,
            realizedPnl = a.realizedPnl + pnl, history = (listOf(msg) + a.history).take(100), lastAction = msg))
    }

    fun sellAll(context: Context, price: Double): SimAccount {
        require(price > 0)
        val a = load(context)
        require(a.btc > 0) { "Non ci sono BTC virtuali da vendere" }
        return sellAmount(context, price, a.btc * price)
    }

    // Le operazioni restano manuali: nessuna vendita automatica in simulazione.
    fun checkRiskLevels(context: Context, price: Double): SimAccount = load(context)

    private fun save(context: Context, a: SimAccount): SimAccount {
        val arr = JSONArray()
        a.history.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("eur", a.eur.toFloat())
            .putFloat("btc", a.btc.toFloat())
            .putFloat("entry", a.averageEntry.toFloat())
            .putFloat("pnl", a.realizedPnl.toFloat())
            .putString("history", arr.toString())
            .putString("last_action", a.lastAction)
            .apply()
        return a
    }
}
