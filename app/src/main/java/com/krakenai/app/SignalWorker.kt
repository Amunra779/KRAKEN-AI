package com.krakenai.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SignalWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            val market = KrakenApi.fetch()
            SimulationEngine.checkRiskLevels(applicationContext, market.price)
            val prefs = applicationContext.getSharedPreferences("kraken_signal_alerts", Context.MODE_PRIVATE)
            val previous = prefs.getString("last_signal", "ATTENDI")
            if (market.signal != previous && market.signal != "ATTENDI") sendNotification(market.signal, market.price)
            prefs.edit().putString("last_signal", market.signal).apply()
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }

    private fun sendNotification(signal: String, price: Double) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "kraken_signals"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Segnali KRAKEN AI", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("KRAKEN AI • " + signal)
            .setContentText("BTC/EUR: " + "€" + "%.2f".format(price) + " • Segnale tecnico da verificare")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        manager.notify(if (signal == "POSSIBILE COMPRA") 101 else 102, notification)
    }
}
