package com.goldai.analyst

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.*

private val Gold = Color(0xFFD4AF37)
private val Black = Color(0xFF090909)
private val Panel = Color(0xFF191919)
private val Grey = Color.LightGray

data class Candle(
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double
)

data class Analysis(
    val price: Double,
    val signal: String,
    val score: Int,
    val newsImpactScore: Int,
    val entry: Double,
    val sl: Double,
    val tp1: Double,
    val tp2: Double,
    val mainTrend: String,
val details: String,
val atr: Double,
val dxyChange: Double?,
val wtiChange: Double?
)

data class TimeframeResult(
    val timeframe: String,
    val signal: String,
    val score: Int
)
data class TradeLevels(
    val entry: Double,
    val sl: Double,
    val tp1: Double,
    val tp2: Double
)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                GoldScreen()
            }
        }
    }
}

private suspend fun getLivePrice(): Double =
    withContext(Dispatchers.IO) {

        val url = URL(
            "https://api.bybit.com/v5/market/tickers" +
                "?category=linear&symbol=XAUUSDT"
        )

        val connection =
            url.openConnection() as HttpURLConnection

        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.requestMethod = "GET"

        try {
            val responseCode = connection.responseCode

            val responseStream =
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

            val response = responseStream
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: throw Exception("Empty response from Bybit")

            check(responseCode == HttpURLConnection.HTTP_OK) {
                "Bybit HTTP error: $responseCode — $response"
            }

            val json = JSONObject(response)

            check(json.getInt("retCode") == 0) {
                json.optString("retMsg", "Bybit API error")
            }

            val list = json
                .getJSONObject("result")
                .getJSONArray("list")

            check(list.length() > 0) {
                "Bybit returned empty ticker list"
            }

            val price = list
                .getJSONObject(0)
                .getString("lastPrice")
                .toDouble()

            check(price.isFinite() && price > 0.0) {
                "Invalid gold price: $price"
            }

            price

        } finally {
            connection.disconnect()
        }
    }


data class EconomicNews(
    val title: String,
    val source: String,
    val date: String,
    val impact: String
)
private fun isRecentNews(dateText: String): Boolean {
    val formats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss z",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )

    for (format in formats) {
        try {
            val parser = SimpleDateFormat(format, Locale.US)
            parser.isLenient = false

            val date = parser.parse(dateText) ?: continue
            val age = System.currentTimeMillis() - date.time

            if (age in 0..86400000L) {
                return true
            }
        } catch (_: Exception) {
        }
    }

    return false
}
private suspend fun getEconomicNews(): List<EconomicNews> =
    withContext(Dispatchers.IO) {
        val feeds = listOf(
            "Federal Reserve" to "https://www.federalreserve.gov/feeds/press_all.xml",
            "BLS" to "https://www.bls.gov/feed/news_release/rss.xml"
        )

        val news = mutableListOf<EconomicNews>()

        for ((source, feedUrl) in feeds) {
            var connection: HttpURLConnection? = null

            try {
                connection = URL(feedUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.setRequestProperty("User-Agent", "GOLD-AI-ANALYST")

                val factory = XmlPullParserFactory.newInstance()
                val parser = factory.newPullParser()

                connection.inputStream.bufferedReader().use { reader ->
                    parser.setInput(reader)
                    var event = parser.eventType
                    var title = ""
                    var date = ""
                    var insideItem = false

                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> {
                                when (parser.name.lowercase()) {
                                    "item", "entry" -> {
                                        insideItem = true
                                        title = ""
                                        date = ""
                                    }
                                    "title" -> if (insideItem) {
                                        title = parser.nextText()
                                    }
                                    "pubdate", "published", "updated" ->
                                        if (insideItem) date = parser.nextText()
                                }
                            }

                            XmlPullParser.END_TAG -> {
                                if (parser.name.equals("item", true) ||
                                    parser.name.equals("entry", true)
                                ) {
                                    if (title.isNotBlank()) {
                                        val text = title.lowercase()
val impact = when {

    // HIGH RISK — проверяем в первую очередь
    listOf(
        "fomc",
        "federal open market committee",
        "consumer price index",
        "cpi report",
        "nonfarm payrolls",
        "nfp",
        "interest rate decision",
        "fed rate decision",
        "fed monetary policy decision"
    ).any { it in text } -> "HIGH RISK"

    // BUY BIAS
    listOf(
        "rate cut", "cuts rates", "cut interest rates",
        "inflation cools", "inflation falls",
        "cpi below", "payrolls miss", "weak jobs",
        "unemployment rises"
    ).any { it in text } -> "BUY BIAS"

    // SELL BIAS
    listOf(
        "rate hike", "raises rates", "inflation rises",
        "cpi above", "payrolls beat", "strong jobs",
        "unemployment falls"
    ).any { it in text } -> "SELL BIAS"

    else -> "NEUTRAL"
}

                                        news.add(
                                            EconomicNews(
                                                title = title,
                                                source = source,
                                                date = date,
                                                impact = impact
                                            )
                                        )
                                    }
                                    insideItem = false
                                }
                            }
                        }
                        event = parser.next()
                    }
                }
            } catch (_: Exception) {
                // Если источник недоступен, остальные новости продолжают загружаться.
            } finally {
                connection?.disconnect()
            }
        }

        news.filter { isRecentNews(it.date) }.take(20)
    }


private suspend fun getMarketChangePercent(
    symbol: String
): Double? = withContext(Dispatchers.IO) {

    val url = URL(
        "https://query1.finance.yahoo.com/v8/finance/chart/$symbol?range=5d&interval=1h"
    )

    val connection = url.openConnection() as HttpURLConnection

    connection.connectTimeout = 10000
    connection.readTimeout = 10000
    connection.setRequestProperty("User-Agent", "Mozilla/5.0")

    try {
        val response = connection.inputStream.bufferedReader().use {
            it.readText()
        }

        val result = JSONObject(response)
            .getJSONObject("chart")
            .getJSONArray("result")
            .getJSONObject(0)

        val timestamps = result.getJSONArray("timestamp")

        val closes = result
            .getJSONObject("indicators")
            .getJSONArray("quote")
            .getJSONObject(0)
            .getJSONArray("close")

        val values = mutableListOf<Pair<Long, Double>>()

        for (i in 0 until timestamps.length()) {
            if (!closes.isNull(i)) {
                val time = timestamps.getLong(i)
                val price = closes.optDouble(i, Double.NaN)

                if (price.isFinite() && price > 0.0) {
                    values.add(time to price)
                }
            }
        }

        if (values.size < 4) {
            null
        } else {
            val newPrice = values.last().second
            val newTime = values.last().first

            val targetTime = newTime - 3 * 60 * 60

            val oldValue = values.lastOrNull {
                it.first <= targetTime
            }

            if (oldValue == null) {
                null
            } else {
                val oldPrice = oldValue.second

                val change =
                    (newPrice - oldPrice) / oldPrice * 100.0

                if (change.isFinite()) change else null
            }
        }
    } finally {
        connection.disconnect()
    }
}

private val marketChangeCache =
    mutableMapOf<String, Pair<Long, Double?>>()

private suspend fun getCachedMarketChangePercent(
    symbol: String
): Double? {

    val now = System.currentTimeMillis()

    synchronized(marketChangeCache) {
        val cached = marketChangeCache[symbol]

        if (cached != null) {
            val cacheDuration = if (cached.second != null) {
                300_000L
            } else {
                30_000L
            }

            if (now - cached.first < cacheDuration) {
                return cached.second
            }
        }
    }

    
    val value = try {
        getMarketChangePercent(symbol)
    } catch (e: Exception) {
        null
    }

    synchronized(marketChangeCache) {
        marketChangeCache[symbol] =
    System.currentTimeMillis() to value
    }

    return value
}

private suspend fun getAnalysis(
    frame: String,
    news: List<EconomicNews>
): Analysis =
    withContext(Dispatchers.IO) {

        val interval = when (frame) {
            "M15" -> "15"
            "H1" -> "60"
            "H4" -> "240"
            "D1" -> "D"
            else -> "60"
        }

        val url = URL(
            "https://api.bybit.com/v5/market/kline" +
                "?category=linear&symbol=XAUUSDT" +
                "&interval=$interval&limit=250"
        )

        val connection =
            url.openConnection() as HttpURLConnection

        connection.connectTimeout = 15000
        connection.readTimeout = 15000

        val response = try {
            connection.inputStream.bufferedReader().use {
                it.readText()
            }
        } finally {
            connection.disconnect()
        }

        val json = JSONObject(response)

        check(json.getInt("retCode") == 0) {
            json.optString("retMsg", "Bybit error")
        }

        val array = json.getJSONObject("result")
            .getJSONArray("list")

  val intervalMillis = when (interval) {
    "15" -> 15L * 60 * 1000
    "60" -> 60L * 60 * 1000
    "240" -> 240L * 60 * 1000
    "D" -> 24L * 60 * 60 * 1000
    else -> error("Unsupported timeframe")
}

val now = System.currentTimeMillis()

val candles = mutableListOf<Candle>()

for (i in array.length() - 1 downTo 0) {

    val c = array.getJSONArray(i)

    val candleTime = c.getString(0).toLong()

    // Пропускаем незакрытую свечу
    if (candleTime + intervalMillis > now) {
        continue
    }

    candles.add(
        Candle(
            time = candleTime,
            open = c.getString(1).toDouble(),
            high = c.getString(2).toDouble(),
            low = c.getString(3).toDouble(),
            close = c.getString(4).toDouble()
        )
    )
}

require(candles.size >= 201) {
    "Not enough closed historical candles"
}

require(candles.all { candle ->
    candle.open.isFinite() &&
    candle.high.isFinite() &&
    candle.low.isFinite() &&
    candle.close.isFinite() &&
    candle.open > 0.0 &&
    candle.high > 0.0 &&
    candle.low > 0.0 &&
    candle.close > 0.0 &&
    candle.high >= candle.low &&
    candle.high >= candle.open &&
    candle.high >= candle.close &&
    candle.low <= candle.open &&
    candle.low <= candle.close
}) {
    "Invalid market candle data"
}
        val closes = candles.map { it.close }
        val highs = candles.map { it.high }
        val lows = candles.map { it.low }

        fun ema(period: Int): Double {
    require(period > 0) {
        "EMA period must be positive"
    }

    require(closes.size >= period) {
        "Not enough candles for EMA $period"
    }

    require(closes.all { it.isFinite() && it > 0.0 }) {
        "Invalid candle prices for EMA"
    }

    val multiplier = 2.0 / (period + 1)
    var value = closes.take(period).average()

    for (i in period until closes.size) {
        value = closes[i] * multiplier +
            value * (1.0 - multiplier)
    }

    return value
}

    fun rsi(period: Int = 14): Double {

    require(period > 0) {
        "RSI period must be positive"
    }

    require(closes.size > period) {
        "Not enough data for RSI"
    }

    require(closes.all {
        it.isFinite() && it > 0.0
    }) {
        "Invalid prices for RSI"
    }

    var averageGain = 0.0
    var averageLoss = 0.0

    for (i in 1..period) {
        val difference = closes[i] - closes[i - 1]

        if (difference > 0) {
            averageGain += difference
        } else {
            averageLoss -= difference
        }
    }

    averageGain /= period
    averageLoss /= period

    for (i in period + 1 until closes.size) {
        val difference = closes[i] - closes[i - 1]

        val gain = max(difference, 0.0)
        val loss = max(-difference, 0.0)

        averageGain =
            (averageGain * (period - 1) + gain) / period

        averageLoss =
            (averageLoss * (period - 1) + loss) / period
    }

    if (averageLoss == 0.0 && averageGain == 0.0) return 50.0
    if (averageLoss == 0.0) return 100.0
    if (averageGain == 0.0) return 0.0

    val rs = averageGain / averageLoss
    val result = 100.0 - (100.0 / (1.0 + rs))

    require(result.isFinite()) {
        "Invalid RSI result"
    }

    return result.coerceIn(0.0, 100.0)
}
        fun atr(period: Int = 14): Double {
            require(closes.size > period) {
                "Not enough data for ATR"
            }

            val trueRanges = mutableListOf<Double>()
require(
    highs.size == closes.size &&
    lows.size == closes.size
) {
    "Invalid candle data"
}

require(
    highs.all { it.isFinite() } &&
    lows.all { it.isFinite() } &&
    closes.all { it.isFinite() }
) {
    "Invalid OHLC values"
}
            for (i in 1 until closes.size) {
                val tr = max(
                    highs[i] - lows[i],
                    max(
                        abs(highs[i] - closes[i - 1]),
                        abs(lows[i] - closes[i - 1])
                    )
                )
                trueRanges.add(tr)
            }

            var value = trueRanges.take(period).average()

            for (i in period until trueRanges.size) {
                value = (value * (period - 1) + trueRanges[i]) / period
            }

            return value
        }
      fun macdHistogram(): Double {

    require(closes.size >= 34) {
        "Not enough candles for MACD"
    }

    require(closes.all {
        it.isFinite() && it > 0.0
    }) {
        "Invalid prices for MACD"
    }

    fun calculateEma(
        values: List<Double>,
        period: Int
    ): List<Double> {

        require(period > 0 && values.size >= period) {
            "Not enough values for EMA"
        }

        require(values.all { it.isFinite() }) {
            "Invalid values for EMA"
        }

        val result = MutableList(values.size) { 0.0 }

        val multiplier = 2.0 / (period + 1)

        var ema = values.take(period).average()

        result[period - 1] = ema

        for (i in period until values.size) {
            ema = values[i] * multiplier +
                ema * (1.0 - multiplier)

            result[i] = ema
        }

        return result
    }

    val fast = calculateEma(closes, 12)
    val slow = calculateEma(closes, 26)

    val macdLine = mutableListOf<Double>()

    for (i in 25 until closes.size) {
        macdLine.add(fast[i] - slow[i])
    }

    val signalLine = calculateEma(macdLine, 9)

    val histogram = macdLine.last() - signalLine.last()

    require(histogram.isFinite()) {
        "Invalid MACD histogram"
    }

    return histogram
}

        val price = closes.last()
        val rsiValue = rsi()
        val ema9 = ema(9)
        val ema21 = ema(21)
        val ema50 = ema(50)
        val ema200 = ema(200)
        val mainTrend = when {
    price > ema50 && ema50 > ema200 -> "BULLISH"
    price < ema50 && ema50 < ema200 -> "BEARISH"
    else -> "NEUTRAL"
}
        val atrValue = atr()
        val macd = macdHistogram()

        val periodHigh = highs.takeLast(20).maxOrNull()!!
        val periodLow = lows.takeLast(20).minOrNull()!!

        val middle = closes.takeLast(20).average()
        val deviation = sqrt(
            closes.takeLast(20).map {
                (it - middle).pow(2)
            }.average()
        )

        val upperBand = middle + 2 * deviation
        val lowerBand = middle - 2 * deviation

        val stochastic = if (periodHigh == periodLow) {
            50.0
        } else {
            (price - periodLow) /
                (periodHigh - periodLow) * 100
        }
val period = 14

var smoothedTR = 0.0
var smoothedPlusDM = 0.0
var smoothedMinusDM = 0.0

for (i in 1..period) {
    val upMove = highs[i] - highs[i - 1]
    val downMove = lows[i - 1] - lows[i]

    val plusDM =
        if (upMove > downMove && upMove > 0.0) upMove else 0.0

    val minusDM =
        if (downMove > upMove && downMove > 0.0) downMove else 0.0

    val tr = max(
        highs[i] - lows[i],
        max(
            abs(highs[i] - closes[i - 1]),
            abs(lows[i] - closes[i - 1])
        )
    )

    smoothedTR += tr
    smoothedPlusDM += plusDM
    smoothedMinusDM += minusDM
}

var positiveDI =
    smoothedPlusDM / max(smoothedTR, 0.000001) * 100.0

var negativeDI =
    smoothedMinusDM / max(smoothedTR, 0.000001) * 100.0

fun calculateDx(): Double {
    val denominator = positiveDI + negativeDI

    return if (denominator <= 0.000001) {
        0.0
    } else {
        abs(positiveDI - negativeDI) / denominator * 100.0
    }
}

val dxValues = mutableListOf<Double>()

// Первое значение DX на основе начальных 14 периодов
dxValues.add(calculateDx())

for (i in period + 1 until closes.size) {
    val upMove = highs[i] - highs[i - 1]
    val downMove = lows[i - 1] - lows[i]

    val plusDM =
        if (upMove > downMove && upMove > 0.0) upMove else 0.0

    val minusDM =
        if (downMove > upMove && downMove > 0.0) downMove else 0.0

    val tr = max(
        highs[i] - lows[i],
        max(
            abs(highs[i] - closes[i - 1]),
            abs(lows[i] - closes[i - 1])
        )
    )

    smoothedTR = smoothedTR - smoothedTR / period + tr
    smoothedPlusDM =
        smoothedPlusDM - smoothedPlusDM / period + plusDM
    smoothedMinusDM =
        smoothedMinusDM - smoothedMinusDM / period + minusDM

    positiveDI =
        smoothedPlusDM / max(smoothedTR, 0.000001) * 100.0

    negativeDI =
        smoothedMinusDM / max(smoothedTR, 0.000001) * 100.0

    dxValues.add(calculateDx())
}

require(dxValues.size >= period) {
    "Not enough DX values for ADX"
}

var adx = dxValues.take(period).average()

for (i in period until dxValues.size) {
    adx = (adx * (period - 1) + dxValues[i]) / period
}

require(adx.isFinite()) {
    "Invalid ADX result"
}

var buy = 0
var sell = 0
// ADX directional confirmation
if (positiveDI > negativeDI) {
    buy++
} else if (negativeDI > positiveDI) {
    sell++
}
       // RSI directional confirmation
if (rsiValue >= 55 && rsiValue < 70) {
    buy++
} else if (rsiValue <= 45 && rsiValue > 30) {
    sell++
}

        if (macd > 0) {
    buy++
} else if (macd < 0) {
    sell++
}

        if (price > ema9) buy++
else if (price < ema9) sell++

if (price > ema21) buy++
else if (price < ema21) sell++

if (price > ema50) buy++
else if (price < ema50) sell++

if (price > ema200) buy++
else if (price < ema200) sell++

        if (price > middle && price < upperBand) {
    buy++
} else if (price < middle && price > lowerBand) {
    sell++
}

       if (stochastic > 50 && stochastic < 80) {
    buy++
} else if (stochastic < 50 && stochastic > 20) {
    sell++
}

        if (adx < 20) {
            buy = min(buy, 5)
            sell = min(sell, 5)
        }
        val dxyChange = try {
            getCachedMarketChangePercent("DX-Y.NYB")
        } catch (e: Exception) {
            null
        }

        val wtiChange = try {
            getCachedMarketChangePercent("CL=F")
        } catch (e: Exception) {
            null
        }

        // DXY: рост доллара давит на золото
        if (dxyChange != null) {
            if (dxyChange >= 0.10) sell += 2
            else if (dxyChange <= -0.10) buy += 2
        }

        // WTI: дополнительный слабый фактор
        if (wtiChange != null) {
            if (wtiChange >= 0.30) buy++
            else if (wtiChange <= -0.30) sell++
        }
    val newsImpactScore = news
    .filter { isRecentNews(it.date) }
    .fold(0) { total, item ->
        total + when (item.impact) {
            "BUY BIAS" -> 20
            "SELL BIAS" -> -20
            else -> 0
        }
    }
    .coerceIn(-100, 100)
 val difference = buy - sell

val highRiskNews = news.any { item ->
    item.impact == "HIGH RISK" &&
    isRecentNews(item.date)
}
val hasBuyNews = news.any { item ->
    item.impact == "BUY BIAS" &&
    isRecentNews(item.date)
}

val hasSellNews = news.any { item ->
    item.impact == "SELL BIAS" &&
    isRecentNews(item.date)
}

val conflictingNews = hasBuyNews && hasSellNews
val newsVotes = newsImpactScore / 20
val finalDifference = difference + newsVotes

val signal = when {
    highRiskNews || conflictingNews -> "WAIT"

    finalDifference >= 5 &&
        mainTrend == "BULLISH" &&
        adx >= 20 -> "BUY"

    finalDifference <= -5 &&
        mainTrend == "BEARISH" &&
        adx >= 20 -> "SELL"

    else -> "WAIT"
}

val totalVotes = buy + sell + abs(newsVotes)

val baseScore = if (totalVotes > 0) {
    (abs(finalDifference).toDouble() / totalVotes * 100)
        .roundToInt()
        .coerceIn(0, 100)
} else {
    0
}

val adxFactor = when {
    adx < 20 -> 0.6
    adx < 25 -> 0.8
    adx <= 40 -> 1.0
    else -> 0.9
}

val score = if (signal == "WAIT") {
    0
} else {
    (baseScore * adxFactor)
        .roundToInt()
        .coerceIn(0, 100)
}

        val stopDistance = atrValue * 1.5
        val entry = price

        val sl = when (signal) {
            "BUY" -> entry - stopDistance
            "SELL" -> entry + stopDistance
            else -> entry
        }

        val tp1 = when (signal) {
            "BUY" -> entry + stopDistance * (2.0 / 1.5)
"SELL" -> entry - stopDistance * (2.0 / 1.5)
            else -> entry
        }

        val tp2 = when (signal) {
            "BUY" -> entry + stopDistance * 2.0
            "SELL" -> entry - stopDistance * 2.0
            else -> entry
        }

        Analysis(
    price = price,
    signal = signal,
    score = score,
    newsImpactScore = newsImpactScore,
    entry = entry,
            sl = sl,
            tp1 = tp1,
            tp2 = tp2,
            mainTrend = mainTrend,
            atr = atrValue,
            details = "RSI %.1f | MACD %.3f | ADX %.1f".format(
    rsiValue, macd, adx
),
dxyChange = dxyChange,
wtiChange = wtiChange
        )
    }
private suspend fun getMultiTimeframeAnalysis(
    news: List<EconomicNews>
): Map<String, Analysis> {

    val timeframes = listOf("M15", "H1", "H4", "D1")

    val results = linkedMapOf<String, Analysis>()

    for (timeframe in timeframes) {
        results[timeframe] = getAnalysis(timeframe, news)
    }

    return results
}
        
private fun getConfirmedSignal(
    results: List<TimeframeResult>
): String {

    if (results.size != 4) return "WAIT"

    val h4 = results.find { it.timeframe == "H4" }?.signal
    val d1 = results.find { it.timeframe == "D1" }?.signal

    val buyCount = results.count { it.signal == "BUY" }
    val sellCount = results.count { it.signal == "SELL" }

    return when {
        buyCount >= 3 && h4 == "BUY" && d1 == "BUY" -> "BUY"
        sellCount >= 3 && h4 == "SELL" && d1 == "SELL" -> "SELL"
        else -> "WAIT"
    }
}

private fun getSignalQuality(
    results: List<TimeframeResult>,
    signal: String
): String {

    if (signal == "WAIT" || results.size != 4) {
        return "WEAK"
    }

    val matchingResults = results.filter {
        it.signal == signal
    }

    val matchingCount = matchingResults.size

    val averageScore = if (matchingResults.isNotEmpty()) {
        matchingResults.map { it.score }.average()
    } else {
        0.0
    }

    return when {
        matchingCount == 4 && averageScore >= 70 -> "STRONG"
        matchingCount >= 3 && averageScore >= 60 -> "MEDIUM"
        else -> "WEAK"
    }
}

private fun calculateTradeLevels(
    signal: String,
    price: Double,
    atr: Double
): TradeLevels {

    val entry = price

    require(price.isFinite() && price > 0.0) {
        "Invalid market price"
    }

    require(atr.isFinite() && atr > 0.0) {
        "Invalid ATR"
    }

    val stopDistance = atr * 1.5

    val sl = when (signal) {
        "BUY" -> entry - stopDistance
        "SELL" -> entry + stopDistance
        else -> entry
    }

    val tp1 = when (signal) {
        "BUY" -> entry + stopDistance * (2.0 / 1.5)
        "SELL" -> entry - stopDistance * (2.0 / 1.5)
        else -> entry
    }

    val tp2 = when (signal) {
        "BUY" -> entry + stopDistance * 2.0
        "SELL" -> entry - stopDistance * 2.0
        else -> entry
    }

    return TradeLevels(entry, sl, tp1, tp2)
}
private fun calculateRiskReward(
    levels: TradeLevels,
    signal: String
): Double {

    if (signal != "BUY" && signal != "SELL") {
        return 0.0
    }

    val risk = kotlin.math.abs(
        levels.entry - levels.sl
    )

    val reward = kotlin.math.abs(
        levels.tp1 - levels.entry
    )

    if (risk <= 0.0 || reward <= 0.0) {
        return 0.0
    }

    return reward / risk
}
@Composable
fun GoldScreen() {

    var timeframe by remember { mutableStateOf("H1") }
    var analysis by remember { mutableStateOf<Analysis?>(null) }
    var confirmedSignal by remember {
    mutableStateOf("WAIT")
}
    var timeframeResults by remember {
    mutableStateOf<List<TimeframeResult>>(emptyList())
}
    var livePrice by remember { mutableStateOf<Double?>(null) }

    var analysisError by remember { mutableStateOf("") }
    var tickerError by remember { mutableStateOf("") }

    var loading by remember { mutableStateOf(true) }
    var isRunning by remember { mutableStateOf(true) }

    var connectionStatus by remember { mutableStateOf("CONNECTING") }
    var lastUpdate by remember { mutableStateOf("--:--:--") }
    var economicNews by remember { mutableStateOf<List<EconomicNews>>(emptyList()) }
val currentPrice = livePrice
val currentAtr = analysis?.atr
val signalQuality = getSignalQuality(
    timeframeResults,
    confirmedSignal
)
val tradeLevels = if (
    confirmedSignal != "WAIT" &&
    signalQuality != "WEAK" &&
    currentPrice != null &&
    currentAtr != null
) {
    calculateTradeLevels(
        confirmedSignal,
        currentPrice,
        currentAtr
    )
} else {
    null
}
val riskReward = tradeLevels?.let {
    calculateRiskReward(it, confirmedSignal)
}
val averageTimeframeScore = if (confirmedSignal != "WAIT") {
    timeframeResults
        .filter { it.signal == confirmedSignal }
        .map { it.score }
        .average()
} else {
    0.0
}
val approvedTradeLevels = if (
    riskReward != null &&
    riskReward >= 1.3 &&
    averageTimeframeScore >= 65.0
) {
    tradeLevels
} else {
    null
}
    LaunchedEffect(Unit) {
        while (true) {
            try {
                economicNews = getEconomicNews()
            } catch (_: Exception) {
                // Сохраняем последние загруженные новости.
            }
            delay(5 * 60 * 1000L)
        }
    }

    LaunchedEffect(isRunning, timeframe) {

        if (isRunning) {

            connectionStatus = "CONNECTING"

            coroutineScope {

                // LIVE PRICE: обновление каждые 2 секунды
                launch {
                    while (true) {
                        try {
                            livePrice = getLivePrice()
                            connectionStatus = "LIVE"
                            tickerError = ""

                            lastUpdate = SimpleDateFormat(
                                "HH:mm:ss",
                                Locale.getDefault()
                            ).format(Date())

                        } catch (e: Exception) {
                            connectionStatus = "OFFLINE"
                            tickerError = e.message ?: "Connection error"
                        }

                        loading = false
                        delay(2000)
                    }
                }

                // TECHNICAL ANALYSIS: обновление каждые 15 секунд
                launch {
                    while (true) {
                        try {
                           val allAnalyses = getMultiTimeframeAnalysis(economicNews)

analysis = allAnalyses[timeframe]
    ?: error("Selected timeframe analysis unavailable")

timeframeResults = listOf("M15", "H1", "H4", "D1").map { frame ->
    val result = allAnalyses[frame]
        ?: error("Missing analysis for $frame")

    TimeframeResult(
        timeframe = frame,
        signal = result.signal,
        score = result.score
    )
}

confirmedSignal = getConfirmedSignal(timeframeResults)
analysisError = ""
                        } catch (e: Exception) {
                            analysisError = e.message ?: "Analysis error"
                        }

                        loading = false
                        delay(15000)
                    }
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Black
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text(
                "GOLD AI ANALYST",
                color = Gold,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                "BYBIT XAUUSDT • MARKET ANALYSIS",
                color = Grey
            )

            Spacer(Modifier.height(20.dp))

            Text("LIVE PRICE", color = Grey)

            Text(
                livePrice?.let { "%.2f".format(it) }
                    ?: if (loading) "Loading..." else "--",
                color = Gold,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(10.dp))

            Text(
                "STATUS: " +
                    if (!isRunning) "STOPPED" else connectionStatus,
                color = when {
                    !isRunning -> Color.Yellow
                    connectionStatus == "LIVE" -> Color.Green
                    else -> Color.Red
                },
                fontWeight = FontWeight.Bold
            )

            Text(
                "LAST UPDATE: $lastUpdate",
                color = Grey,
                fontSize = 12.sp
            )

            Spacer(Modifier.height(20.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Button(
                    onClick = { isRunning = true },
                    enabled = !isRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2E7D32)
                    )
                ) {
                    Text("START")
                }

                Button(
                    onClick = { isRunning = false },
                    enabled = isRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFC62828)
                    )
                ) {
                    Text("STOP")
                }
            }

            Spacer(Modifier.height(20.dp))

            Text("TIMEFRAME", color = Gold)

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("M15", "H1", "H4", "D1").forEach { frame ->

                    Button(
                        onClick = { timeframe = frame },
                        colors = ButtonDefaults.buttonColors(
                            containerColor =
                                if (timeframe == frame) Gold else Panel,
                            contentColor =
                                if (timeframe == frame) Black else Color.White
                        )
                    ) {
                        Text(frame)
                    }
                }
            }

            Spacer(Modifier.height(25.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = Panel
                )
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {

                    Text("ANALYSIS SIGNAL", color = Grey)

                    Text(
                        "MAIN TREND: ${analysis?.mainTrend ?: "UNKNOWN"}",
                        color = when (analysis?.mainTrend) {
                            "BULLISH" -> Color(0xFF4CAF50)
                            "BEARISH" -> Color.Red
                            else -> Gold
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        confirmedSignal,
                        color = when (confirmedSignal) {
                            "BUY" -> Color(0xFF4CAF50)
                            "SELL" -> Color.Red
                            else -> Gold
                        },
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "Signal strength: ${analysis?.score ?: 0}%",
                        color = Grey
                    )
                    Text(
    "SIGNAL QUALITY: $signalQuality",
    color = when (signalQuality) {
        "STRONG" -> Color(0xFF4CAF50)
        "MEDIUM" -> Gold
        else -> Color.Red
    },
    fontWeight = FontWeight.Bold,
    fontSize = 14.sp
)
Spacer(Modifier.height(15.dp))
Text(
    "AVERAGE TIMEFRAME SCORE: ${"%.1f".format(averageTimeframeScore)}",
    color = if (averageTimeframeScore >= 60.0) Color.Green else Color.Red,
    fontSize = 13.sp
)
Text(
    "MULTI-TIMEFRAME ANALYSIS",
    color = Gold,
    fontSize = 14.sp,
    fontWeight = FontWeight.Bold
)

Spacer(Modifier.height(8.dp))

timeframeResults.forEach { result ->

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {

        Text(
            result.timeframe,
            color = Grey,
            fontWeight = FontWeight.Bold
        )

        Text(
            result.signal,
            color = when (result.signal) {
                "BUY" -> Color(0xFF4CAF50)
                "SELL" -> Color.Red
                else -> Gold
            },
            fontWeight = FontWeight.Bold
        )

        Text(
            "${result.score}%",
            color = Grey
        )
    }
}
                    Spacer(Modifier.height(15.dp))

                    Info("Entry", approvedTradeLevels?.entry)
Info("Stop Loss", approvedTradeLevels?.sl)
Info("Take Profit 1", approvedTradeLevels?.tp1)
Info("Take Profit 2", approvedTradeLevels?.tp2)
Info("Risk / Reward", riskReward)
                    Spacer(Modifier.height(12.dp))

                    Text(
                        analysis?.details ?: "Waiting for analysis",
                        color = Grey,
                        fontSize = 12.sp
                    )

                    if (tickerError.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Price error: $tickerError",
                            color = Color.Red,
                            fontSize = 12.sp
                        )
                    }

                    if (analysisError.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Analysis error: $analysisError",
                            color = Color.Red,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Panel)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "ECONOMIC NEWS",
                        color = Gold,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(10.dp))

                    if (economicNews.isEmpty()) {
                        Text(
                            "Loading news or sources unavailable",
                            color = Grey,
                            fontSize = 13.sp
                        )
                    } else {
                        economicNews.take(10).forEach { item ->
                            Text(
                                item.title,
                                color = Color.White,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "${item.source} • ${item.date}",
                                color = Grey,
                                fontSize = 11.sp
                            )
                            Text(
                                item.impact,
                                color = if (item.impact == "HIGH RISK") {
                                    Color(0xFFFF9800)
                                } else {
                                    Grey
                                },
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Text(
                "Technical analysis only • No automatic trading",
                color = Grey,
                fontSize = 12.sp
            )
        }
    }
}


@Composable
private fun Info(label: String, value: Double?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Grey)
        Text(
            value?.let { "%.2f".format(it) } ?: "--",
            color = Color.White,
            fontWeight = FontWeight.Bold
        )
    }
}
