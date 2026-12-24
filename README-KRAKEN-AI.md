# KRAKEN AI — Android

Prima versione tecnica per monitorare BTC/USD con dati pubblici Kraken.

## Funzioni presenti
- Prezzo BTC/USD tramite endpoint pubblico OHLC Kraken (candela a 1 ora).
- Indicatori RSI 14, EMA 20/50/200, MACD e bande di Bollinger.
- Segnali basati su regole: POSSIBILE COMPRA, POSSIBILE VENDI, ATTENDI.
- Interfaccia Android scura, aggiornamento all'apertura e pulsante manuale.
- Nessun ordine reale o accesso alle credenziali Kraken.

## APK
Il workflow GitHub Actions "Build KRAKEN AI APK" compila un APK debug a ogni push su main o su avvio manuale. Scaricare l'artefatto dalla relativa esecuzione Actions.

## Limiti di questa prima versione
Portafoglio simulato completo, gestione ordini virtuali, stop-loss, take-profit, commissioni, storico e notifiche in background non sono ancora implementati. Saranno aggiunti dopo la verifica della prima compilazione.

I segnali sono indicatori sperimentali, non costituiscono consulenza finanziaria e non garantiscono risultati.
