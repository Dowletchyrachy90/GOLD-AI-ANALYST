package com.goldai.analyst
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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
val wtiChange: Double?,
val turtleSoupSignal: String = "WAIT",
    val turtleSoupEntry: Double? = null,
    val turtleSoupStopLoss: Double? = null,
    val turtleSoupReason: String = "No setup"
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
data class SilverBulletResult(
    val activeWindow: Boolean,
    val signal: String,
    val liquiditySweep: Boolean,
    val displacement: Boolean,
    val fvg: Boolean,
    val entry: Double?,
    val stopLoss: Double?,
    val reason: String,
    val takeProfit: Double? = null
)
data class TurtleSoupResult(
    val signal: String,
    val pdh: Double?,
    val pdl: Double?,
    val liquiditySweep: Boolean,
    val reason: String,
    val sweepHigh: Double? = null,
    val sweepLow: Double? = null,
    val entry: Double? = null,
    val stopLoss: Double? = null
)
data class PreviousDayLevels(
    val pdh: Double,
    val pdl: Double
)
private fun detectTurtleSoup(
    candles: List<Candle>,
    pdh: Double,
    pdl: Double,
    atr: Double
): TurtleSoupResult {

    if (
        candles.size < 2 ||
        !pdh.isFinite() ||
        !pdl.isFinite() ||
        !atr.isFinite() ||
        pdh <= 0.0 ||
        pdl <= 0.0 ||
        atr <= 0.0 ||
        pdh <= pdl
    ) {
        return TurtleSoupResult(
            "WAIT", pdh, pdl, false,
            "Invalid Turtle Soup data"
        )
    }

    val candle = candles.last()

    if (
        !candle.open.isFinite() ||
        !candle.high.isFinite() ||
        !candle.low.isFinite() ||
        !candle.close.isFinite() ||
        candle.high < candle.low ||
        candle.high < maxOf(candle.open, candle.close) ||
        candle.low > minOf(candle.open, candle.close)
    ) {
        return TurtleSoupResult(
            "WAIT", pdh, pdl, false,
            "Invalid candle data"
        )
    }

    val body = kotlin.math.abs(candle.close - candle.open)

    val lowerWick =
        minOf(candle.open, candle.close) - candle.low

    val upperWick =
        candle.high - maxOf(candle.open, candle.close)

    val minimumSweep = atr * 0.10
val minimumReturn = atr * 0.05

val bullishSweep =
    candle.low < pdl &&
    candle.close > pdl &&
    candle.close > candle.open &&
    (pdl - candle.low) >= minimumSweep &&
    (candle.close - pdl) >= minimumReturn &&
    lowerWick >= body

val bearishSweep =
    candle.high > pdh &&
    candle.close < pdh &&
    candle.close < candle.open &&
    (candle.high - pdh) >= minimumSweep &&
    (pdh - candle.close) >= minimumReturn &&
    upperWick >= body

    return when {

        bullishSweep -> TurtleSoupResult(
            signal = "BUY",
            pdh = pdh,
            pdl = pdl,
            liquiditySweep = true,
            sweepLow = candle.low,
            entry = candle.close,
            stopLoss = candle.low,
            reason = "Bullish Turtle Soup: ATR sweep + rejection wick"
        )

        bearishSweep -> TurtleSoupResult(
            signal = "SELL",
            pdh = pdh,
            pdl = pdl,
            liquiditySweep = true,
            sweepHigh = candle.high,
            entry = candle.close,
            stopLoss = candle.high,
            reason = "Bearish Turtle Soup: ATR sweep + rejection wick"
        )

        else -> TurtleSoupResult(
            signal = "WAIT",
            pdh = pdh,
            pdl = pdl,
            liquiditySweep = false,
            reason = "No confirmed Turtle Soup setup"
        )
    }
}
private fun isSilverBulletWindow(timestamp: Long): Boolean {
    val zone = java.time.ZoneId.of("America/New_York")

    // M15 candle closing time
    val closeTime = java.time.Instant
        .ofEpochMilli(timestamp + 15L * 60L * 1000L)
        .atZone(zone)

    val minutes = closeTime.hour * 60 + closeTime.minute

    return (minutes >= 180 && minutes < 240) ||
       (minutes >= 600 && minutes < 660)
}


private fun detectLiquiditySweep(
    candles: List<Candle>,
    atr: Double,
    lookback: Int = 40
): String {

    if (
        lookback < 5 ||
        candles.size < lookback.coerceAtMost(40) ||
        !atr.isFinite() ||
        atr <= 0.0
    ) {
        return "WAIT"
    }

    val sweepIndex = candles.lastIndex
    val last = candles.last()

    // Validate OHLC data
    if (candles.any { candle ->
        !candle.open.isFinite() ||
        !candle.high.isFinite() ||
        !candle.low.isFinite() ||
        !candle.close.isFinite() ||
        candle.low <= 0.0 ||
        candle.high <= candle.low ||
        candle.open < candle.low ||
        candle.open > candle.high ||
        candle.close < candle.low ||
        candle.close > candle.high
    }) {
        return "WAIT"
    }

    // Search only confirmed pivots within the lookback window.
    // Two candles on the left and two on the right are required.
    // The sweep candle itself cannot confirm a pivot.
    val startIndex = maxOf(2, sweepIndex - lookback)
    val endIndex = sweepIndex - 3

    if (startIndex > endIndex) {
        return "WAIT"
    }

    var confirmedSwingHigh: Double? = null
    var confirmedSwingLow: Double? = null

    for (i in startIndex..endIndex) {

        val pivot = candles[i]

        val isSwingHigh =
            pivot.high > candles[i - 1].high &&
            pivot.high > candles[i - 2].high &&
            pivot.high > candles[i + 1].high &&
            pivot.high > candles[i + 2].high

        val isSwingLow =
            pivot.low < candles[i - 1].low &&
            pivot.low < candles[i - 2].low &&
            pivot.low < candles[i + 1].low &&
            pivot.low < candles[i + 2].low

        if (isSwingHigh) {
            confirmedSwingHigh = pivot.high
        }

        if (isSwingLow) {
            confirmedSwingLow = pivot.low
        }
    }

    val body = abs(last.close - last.open)
    val lowerWick = minOf(last.open, last.close) - last.low
    val upperWick = last.high - maxOf(last.open, last.close)

    val minimumSweep = atr * 0.10

    return when {

        // Bullish liquidity sweep
        confirmedSwingLow != null &&
            last.low < confirmedSwingLow - minimumSweep &&
            last.close > confirmedSwingLow &&
            last.close > last.open &&
            lowerWick >= body * 0.5 -> "BUY"

        // Bearish liquidity sweep
        confirmedSwingHigh != null &&
            last.high > confirmedSwingHigh + minimumSweep &&
            last.close < confirmedSwingHigh &&
            last.close < last.open &&
            upperWick >= body * 0.5 -> "SELL"

        else -> "WAIT"
    }
}

private fun detectDisplacement(
    candles: List<Candle>,
    atr: Double,
    direction: String
): Boolean {
    if (candles.isEmpty() ||
        !atr.isFinite() ||
        atr <= 0.0
    ) return false

    val candle = candles.last()

    if (!candle.open.isFinite() ||
        !candle.high.isFinite() ||
        !candle.low.isFinite() ||
        !candle.close.isFinite() ||
        candle.high <= candle.low
    ) return false

    val body = abs(candle.close - candle.open)
    val range = candle.high - candle.low

    if (body < atr * 0.7 ||
        body / range < 0.6
    ) return false

    return when (direction) {
        "BUY" -> candle.close > candle.open
        "SELL" -> candle.close < candle.open
        else -> false
    }
}



private fun detectFVG(
    candles: List<Candle>,
    direction: String
): Boolean {
    if (candles.size < 3) return false

    val first = candles[candles.size - 3]
    val third = candles.last()

    return when (direction) {
        "BUY" -> third.low > first.high
        "SELL" -> third.high < first.low
        else -> false
    }
}

private fun detectSmartFVG(
    candles: List<Candle>,
    atr: Double,
    direction: String
): FVGResult {

    if (candles.size < 3 || atr <= 0.0 || !atr.isFinite()) {
        return FVGResult(
            false, direction, 0.0,
            false, null, "Insufficient data"
        )
    }

    val first = candles[candles.size - 3]
    val middle = candles[candles.size - 2]
    val third = candles.last()
val recentCandles = listOf(first, middle, third)

if (recentCandles.any { candle ->
        !candle.open.isFinite() ||
        !candle.high.isFinite() ||
        !candle.low.isFinite() ||
        !candle.close.isFinite() ||
        candle.low <= 0.0 ||
        candle.high < candle.low ||
        candle.high < maxOf(candle.open, candle.close) ||
        candle.low > minOf(candle.open, candle.close)
    }
) {
    return FVGResult(
        false, direction, 0.0,
        false, null, "Invalid candle data"
    )
}
if (direction != "BUY" && direction != "SELL") {
    return FVGResult(
        false, direction, 0.0,
        false, null, "Invalid direction"
    )
}
    val gap = when (direction) {
        "BUY" -> third.low - first.high
        "SELL" -> first.low - third.high
        else -> 0.0
    }

    if (gap <= 0.0) {
        return FVGResult(
            false, direction, 0.0,
            false, null, "No FVG detected"
        )
    }

   val body = kotlin.math.abs(middle.close - middle.open)
val range = middle.high - middle.low

val displacement = when (direction) {
    "BUY" -> middle.close > middle.open &&
            body >= atr * 0.7 &&
            range > 0.0 &&
            body / range >= 0.6

    "SELL" -> middle.close < middle.open &&
            body >= atr * 0.7 &&
            range > 0.0 &&
            body / range >= 0.6

    else -> false
}

    val strong = gap >= atr * 0.15 && displacement

    val entry = when (direction) {
        "BUY" -> (first.high + third.low) / 2.0
        "SELL" -> (third.high + first.low) / 2.0
        else -> null
    }

    val reason = when {
        strong -> "Strong FVG + Displacement"
        displacement -> "Weak FVG - Small Gap"
        else -> "Weak FVG - No Displacement"
    }

    return FVGResult(
        true,
        direction,
        gap,
        strong,
        entry,
        reason
    )
}

private fun calculateOTE(
    candles: List<Candle>,
    direction: String
): OTEResult {

    if (direction != "BUY" && direction != "SELL") {
        return OTEResult(
            false, direction, 0.0, 0.0, null,
            "Invalid direction"
        )
    }

    if (candles.size < 3) {
        return OTEResult(
            false, direction, 0.0, 0.0, null,
            "Not enough candles for Sweep-based OTE"
        )
    }

    // Sweep candle: third from the end.
    val sweepCandle = candles[candles.size - 3]

    // Displacement candle: second from the end.
    val displacementCandle = candles[candles.size - 2]

    // Validate Sweep and Displacement candles.
    val setupCandles = listOf(sweepCandle, displacementCandle)

    if (setupCandles.any { candle ->
        !candle.open.isFinite() ||
        !candle.high.isFinite() ||
        !candle.low.isFinite() ||
        !candle.close.isFinite() ||
        candle.low <= 0.0 ||
        candle.high <= candle.low ||
        candle.open < candle.low ||
        candle.open > candle.high ||
        candle.close < candle.low ||
        candle.close > candle.high
    }) {
        return OTEResult(
            false, direction, 0.0, 0.0, null,
            "Invalid Sweep or Displacement candle"
        )
    }

    val swingHigh: Double
    val swingLow: Double

    when (direction) {

        "BUY" -> {

            if (displacementCandle.close <= displacementCandle.open) {
                return OTEResult(
                    false, direction, 0.0, 0.0, null,
                    "Bullish displacement not confirmed"
                )
            }

            swingLow = sweepCandle.low
            swingHigh = displacementCandle.high
        }

        "SELL" -> {

            if (displacementCandle.close >= displacementCandle.open) {
                return OTEResult(
                    false, direction, 0.0, 0.0, null,
                    "Bearish displacement not confirmed"
                )
            }

            swingHigh = sweepCandle.high
            swingLow = displacementCandle.low
        }

        else -> {
            return OTEResult(
                false, direction, 0.0, 0.0, null,
                "Invalid direction"
            )
        }
    }

    val range = swingHigh - swingLow

    if (!range.isFinite() || range <= 0.0) {
        return OTEResult(
            false, direction, 0.0, 0.0, null,
            "Invalid Sweep-based impulse range"
        )
    }

    val zoneLow: Double
    val zoneHigh: Double

    when (direction) {

        "BUY" -> {
            zoneLow = swingHigh - range * 0.79
            zoneHigh = swingHigh - range * 0.62
        }

        "SELL" -> {
            zoneLow = swingLow + range * 0.62
            zoneHigh = swingLow + range * 0.79
        }

        else -> {
            return OTEResult(
                false, direction, 0.0, 0.0, null,
                "Invalid direction"
            )
        }
    }

    val price = candles.last().close

    if (!price.isFinite() || price <= 0.0 ||
        !zoneLow.isFinite() ||
        !zoneHigh.isFinite() ||
        zoneLow <= 0.0 ||
        zoneHigh <= zoneLow
    ) {
        return OTEResult(
            false, direction, 0.0, 0.0, null,
            "Invalid OTE price or zone"
        )
    }

    val valid = price >= zoneLow && price <= zoneHigh

    return OTEResult(
        valid = valid,
        direction = direction,
        zoneLow = zoneLow,
        zoneHigh = zoneHigh,
        entry = if (valid) price else null,
        reason = if (valid) {
            "Sweep-based OTE confirmed: 0.62-0.79"
        } else {
            "Price outside Sweep-based OTE zone"
        }
    )
}
data class MarketStructureResult(
    val signal: String,
    val bullishMSS: Boolean,
    val bearishMSS: Boolean,
    val bullishBOS: Boolean,
    val bearishBOS: Boolean,
    val swingHigh: Double?,
    val swingLow: Double?,
    val reason: String,
    val trend: String = "NEUTRAL"
)
data class FVGResult(
    val detected: Boolean,
    val direction: String,
    val size: Double,
    val strong: Boolean,
    val entry: Double?,
    val reason: String
)
data class OTEResult(
    val valid: Boolean,
    val direction: String,
    val zoneLow: Double,
    val zoneHigh: Double,
    val entry: Double?,
    val reason: String
)

private fun detectMarketStructure(
    candles: List<Candle>,
    atr: Double,
    lookback: Int = 10
): MarketStructureResult {

    fun waitResult(reason: String): MarketStructureResult {
    return MarketStructureResult(
        signal = "WAIT",
        bullishMSS = false,
        bearishMSS = false,
        bullishBOS = false,
        bearishBOS = false,
        swingHigh = null,
        swingLow = null,
        reason = reason,
        trend = "NEUTRAL"
    )
}

    if (lookback < 2 ||
    candles.size < 10 ||
    !atr.isFinite() ||
    atr <= 0.0
) {
    return waitResult("Not enough valid candles or ATR")
}

    val scanBars = maxOf(lookback * 4, 40)
    val recent = candles.takeLast(scanBars)

    if (recent.size < 10) {
        return waitResult("Not enough candles for Pivot detection")
    }

    for (candle in recent) {
        if (
            !candle.open.isFinite() ||
            !candle.high.isFinite() ||
            !candle.low.isFinite() ||
            !candle.close.isFinite() ||
            candle.high < candle.low ||
            candle.high < candle.open ||
            candle.high < candle.close ||
            candle.low > candle.open ||
            candle.low > candle.close
        ) {
            return waitResult("Invalid candle data")
        }
    }

    val pivotHighs = mutableListOf<Pair<Int, Double>>()
    val pivotLows = mutableListOf<Pair<Int, Double>>()

    for (i in 2 until recent.size - 2) {
        val high = recent[i].high
        val low = recent[i].low

        val isPivotHigh = (1..2).all { offset ->
            high > recent[i - offset].high &&
            high > recent[i + offset].high
        }

        val isPivotLow = (1..2).all { offset ->
            low < recent[i - offset].low &&
            low < recent[i + offset].low
        }

        if (isPivotHigh) pivotHighs.add(i to high)
        if (isPivotLow) pivotLows.add(i to low)
    }

    if (pivotHighs.size < 2 || pivotLows.size < 2) {
        return waitResult("Not enough confirmed Swing Points")
    }

    val previousSwingHigh = pivotHighs[pivotHighs.size - 2].second
    val lastSwingHigh = pivotHighs.last().second

    val previousSwingLow = pivotLows[pivotLows.size - 2].second
    val lastSwingLow = pivotLows.last().second

    val higherHigh = lastSwingHigh > previousSwingHigh
    val higherLow = lastSwingLow > previousSwingLow

    val lowerHigh = lastSwingHigh < previousSwingHigh
    val lowerLow = lastSwingLow < previousSwingLow

    val trend = when {
        higherHigh && higherLow -> "BULLISH"
        lowerHigh && lowerLow -> "BEARISH"
        else -> "NEUTRAL"
    }

   val previousClose = recent[recent.size - 2].close
val last = recent.last()

val body = abs(last.close - last.open)
val range = last.high - last.low

val bullishDisplacement =
    last.close > last.open &&
    body >= atr * 0.7 &&
    range > 0.0 &&
    body / range >= 0.6

val bearishDisplacement =
    last.close < last.open &&
    body >= atr * 0.7 &&
    range > 0.0 &&
    body / range >= 0.6

val bullishBreak =
    previousClose <= lastSwingHigh &&
    last.close > lastSwingHigh + atr * 0.1 &&
    bullishDisplacement

val bearishBreak =
    previousClose >= lastSwingLow &&
    last.close < lastSwingLow - atr * 0.1 &&
    bearishDisplacement

val bullishBOS = trend == "BULLISH" && bullishBreak
val bearishBOS = trend == "BEARISH" && bearishBreak

val bullishMSS = trend == "BEARISH" && bullishBreak
val bearishMSS = trend == "BULLISH" && bearishBreak

    val signal = when {
        bullishMSS || bullishBOS -> "BUY"
        bearishMSS || bearishBOS -> "SELL"
        else -> "WAIT"
    }

    val reason = when {
        bullishMSS ->
            "Bullish MSS: price broke above the last Swing High"
        bearishMSS ->
            "Bearish MSS: price broke below the last Swing Low"
        bullishBOS ->
            "Bullish BOS: bullish structure continuation"
        bearishBOS ->
            "Bearish BOS: bearish structure continuation"
        trend == "BULLISH" ->
            "Bullish structure: HH + HL"
        trend == "BEARISH" ->
            "Bearish structure: LH + LL"
        else ->
            "Neutral market structure"
    }

    return MarketStructureResult(
        signal = signal,
        bullishMSS = bullishMSS,
        bearishMSS = bearishMSS,
        bullishBOS = bullishBOS,
        bearishBOS = bearishBOS,
        swingHigh = lastSwingHigh,
        swingLow = lastSwingLow,
       reason = reason,
trend = trend
    )
}

private fun calculateSilverBullet(
    candles: List<Candle>,
    atr: Double
): SilverBulletResult {

    if (candles.size < 20 || !atr.isFinite() || atr <= 0.0) {
        return SilverBulletResult(
            false, "WAIT", false, false,
            false, null, null,
            "Not enough valid data"
        )
    }

    val last = candles.last()

    val activeWindow = isSilverBulletWindow(last.time)

    if (!activeWindow) {
        return SilverBulletResult(
            false, "WAIT", false, false,
            false, null, null,
            "Outside Silver Bullet window"
        )
    }

    // 1. Liquidity Sweep
    val sweep = detectLiquiditySweep(
    candles.dropLast(2),
    atr
)

    if (sweep == "WAIT") {
        return SilverBulletResult(
            true, "WAIT", false, false,
            false, null, null,
            "Liquidity sweep not detected"
        )
    }

    val sweepCandle = candles[candles.size - 3]

    // 2. Displacement
    val displacement = detectDisplacement(
        candles.dropLast(1),
        atr,
        sweep
    )

    // 3. FVG
    val smartFVG = detectSmartFVG(candles, atr, sweep)
    val fvg = smartFVG.detected && smartFVG.strong

// 4. Market Structure — MSS must occur after Sweep

// Determine market structure using candles BEFORE the Sweep.
val preSweepCandles = candles.take(candles.size - 3)

val preSweepStructure = detectMarketStructure(
    preSweepCandles,
    atr
)

// The displacement candle occurs immediately after the Sweep.
val displacementCandle = candles[candles.size - 2]

val mssConfirmed = when (sweep) {

    "BUY" ->
        preSweepStructure.trend == "BEARISH" &&
        preSweepStructure.swingLow != null &&
        sweepCandle.low <
            preSweepStructure.swingLow - atr * 0.1 &&
        sweepCandle.close > preSweepStructure.swingLow &&
        preSweepStructure.swingHigh != null &&
        displacementCandle.close >
            preSweepStructure.swingHigh + atr * 0.1 &&
        displacement

    "SELL" ->
        preSweepStructure.trend == "BULLISH" &&
        preSweepStructure.swingHigh != null &&
        sweepCandle.high >
            preSweepStructure.swingHigh + atr * 0.1 &&
        sweepCandle.close < preSweepStructure.swingHigh &&
        preSweepStructure.swingLow != null &&
        displacementCandle.close <
            preSweepStructure.swingLow - atr * 0.1 &&
        displacement

    else -> false
}

    // 5. OTE
    val ote = calculateOTE(candles, sweep)

    if (!displacement || !fvg || !mssConfirmed || !ote.valid) {
        return SilverBulletResult(
            activeWindow = true,
            signal = "WAIT",
            liquiditySweep = true,
            displacement = displacement,
            fvg = fvg,
            entry = null,
            stopLoss = null,
            reason = "Waiting for full confirmation"
        )
    }

    // 6. FVG zone boundaries
    val first = candles[candles.size - 3]
    val third = candles.last()

    val fvgLow: Double
    val fvgHigh: Double

    when (sweep) {
        "BUY" -> {
            fvgLow = first.high
            fvgHigh = third.low
        }

        "SELL" -> {
            fvgLow = third.high
            fvgHigh = first.low
        }

        else -> {
            return SilverBulletResult(
                true, "WAIT", true, true,
                true, null, null,
                "Invalid direction"
            )
        }
    }

// 7. Intersection of FVG and OTE

// Validate FVG boundaries
if (
    !fvgLow.isFinite() ||
    !fvgHigh.isFinite() ||
    fvgLow <= 0.0 ||
    fvgHigh <= fvgLow
) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid FVG boundaries"
    )
}

val overlapLow = maxOf(fvgLow, ote.zoneLow)
val overlapHigh = minOf(fvgHigh, ote.zoneHigh)

if (
    !overlapLow.isFinite() ||
    !overlapHigh.isFinite() ||
    overlapLow >= overlapHigh
) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "FVG and OTE zones do not overlap"
    )
}

// Minimum overlap width: 0.05 ATR
val overlapWidth = overlapHigh - overlapLow

if (overlapWidth < atr * 0.05) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "FVG + OTE overlap is too narrow"
    )
}

// 8. Current price and pending limit entry
val currentPrice = candles.last().close

if (
    !currentPrice.isFinite() ||
    currentPrice <= 0.0 ||
    currentPrice < overlapLow ||
    currentPrice > overlapHigh
) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Current price outside FVG + OTE overlap"
    )
}

// Entry at the middle of the common zone
val entry = (overlapLow + overlapHigh) / 2.0

// Validate pending limit entry
val validPendingEntry = when (sweep) {
    "BUY" -> currentPrice > entry
    "SELL" -> currentPrice < entry
    else -> false
}

if (!validPendingEntry) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Limit entry already passed or invalid"
    )
}

// 9. Stop Loss beyond Sweep with ATR buffer
val slBuffer = atr * 0.05

val stopLoss = when (sweep) {
    "BUY" -> sweepCandle.low - slBuffer
    "SELL" -> sweepCandle.high + slBuffer

    else -> return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid direction"
    )
}

// Validate Entry and Stop Loss
if (
    !entry.isFinite() ||
    !stopLoss.isFinite() ||
    entry <= 0.0 ||
    stopLoss <= 0.0 ||
    (sweep == "BUY" && entry <= stopLoss) ||
    (sweep == "SELL" && entry >= stopLoss)
) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid entry or stop loss"
    )
}
// 10. Risk / Reward calculation
val risk = abs(entry - stopLoss)

if (!risk.isFinite() || risk <= 0.0) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid risk distance"
    )
}

val riskReward = 1.5

val takeProfit = when (sweep) {
    "BUY" -> entry + risk * riskReward
    "SELL" -> entry - risk * riskReward

    else -> return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid direction"
    )
}

if (!takeProfit.isFinite() || takeProfit <= 0.0) {
    return SilverBulletResult(
        true, "WAIT", true, true,
        true, null, null,
        "Invalid take profit"
    )
}
return SilverBulletResult(
    activeWindow = true,
    signal = sweep,
    liquiditySweep = true,
    displacement = true,
    fvg = true,
    entry = entry,
    stopLoss = stopLoss,
    reason = "Silver Bullet confirmed: FVG + OTE overlap, RR 1:1.5",
    takeProfit = takeProfit
)
  }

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

            val ticker = list.getJSONObject(0)

check(ticker.optString("symbol") == "XAUUSDT") {
    "Unexpected ticker symbol"
}

val priceText = ticker.optString("lastPrice")

check(priceText.isNotBlank()) {
    "Bybit returned empty lastPrice"
}

val price = priceText.toDoubleOrNull()
    ?: throw Exception("Invalid lastPrice format")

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
private fun parseNewsDate(dateText: String): Long? {
    val value = dateText.trim()

    return runCatching {
        Instant.parse(value).toEpochMilli()
    }.getOrNull()
        ?: runCatching {
            OffsetDateTime.parse(
                value,
                DateTimeFormatter.ISO_DATE_TIME
            ).toInstant().toEpochMilli()
        }.getOrNull()
        ?: runCatching {
            ZonedDateTime.parse(
                value,
                DateTimeFormatter.RFC_1123_DATE_TIME
            ).toInstant().toEpochMilli()
        }.getOrNull()
}

private fun isRecentNews(dateText: String): Boolean {
    val publishedAt = parseNewsDate(dateText) ?: return false
    val age = System.currentTimeMillis() - publishedAt

    return age in 0L..86400000L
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
private var previousDayLevelsCache: PreviousDayLevels? = null
private var previousDayLevelsCacheTime = 0L
private var previousDayLevelsCacheSessionStart = 0L

private const val PDH_PDL_CACHE_DURATION = 300_000L
private suspend fun fetchPreviousDayLevels(): PreviousDayLevels =
    withContext(Dispatchers.IO) {

        val zone = java.time.ZoneId.of("America/New_York")
        val now = java.time.ZonedDateTime.now(zone)

        val todayBoundary = java.time.LocalDateTime
            .of(now.toLocalDate(), java.time.LocalTime.of(17, 0))
            .atZone(zone)

        val currentSessionStart = if (now >= todayBoundary) {
            todayBoundary
        } else {
            todayBoundary.minusDays(1)
        }

        for (dayOffset in 1..7) {

            val sessionEnd =
                currentSessionStart.minusDays(dayOffset - 1L)

            val sessionStart =
                sessionEnd.minusDays(1)

            val startMillis =
                sessionStart.toInstant().toEpochMilli()

            val endMillis =
                sessionEnd.toInstant().toEpochMilli()

            try {
                val url = URL(
                    "https://api.bybit.com/v5/market/kline" +
                        "?category=linear&symbol=XAUUSDT" +
                        "&interval=15&start=$startMillis" +
                        "&end=$endMillis&limit=100"
                )

                val connection =
                    url.openConnection() as HttpURLConnection

                connection.connectTimeout = 15000
                connection.readTimeout = 15000

                val response = try {
                    check(
                        connection.responseCode ==
                            HttpURLConnection.HTTP_OK
                    ) {
                        "Bybit PDH/PDL HTTP error"
                    }

                    connection.inputStream.bufferedReader().use {
                        it.readText()
                    }
                } finally {
                    connection.disconnect()
                }

                val json = JSONObject(response)

                check(json.getInt("retCode") == 0) {
                    "Bybit PDH/PDL error: ${json.optString("retMsg")}"
                }

                val array = json.getJSONObject("result")
                    .getJSONArray("list")

                val candles = (0 until array.length())
                    .map { array.getJSONArray(it) }
                    .filter { candle ->
                        val timestamp =
                            candle.getString(0).toLong()

                        timestamp >= startMillis &&
                            timestamp < endMillis
                    }

                if (candles.size < 90) {
                    continue
                }

                val highs = candles.map {
                    it.getString(2).toDouble()
                }

                val lows = candles.map {
                    it.getString(3).toDouble()
                }

                if (
                    !highs.all {
                        it.isFinite() && it > 0.0
                    } ||
                    !lows.all {
                        it.isFinite() && it > 0.0
                    }
                ) {
                    continue
                }

                val pdh = highs.maxOrNull()
                    ?: continue

                val pdl = lows.minOrNull()
                    ?: continue

                if (pdh <= pdl) {
                    continue
                }

                return@withContext PreviousDayLevels(
                    pdh = pdh,
                    pdl = pdl
                )

            } catch (_: Exception) {
                continue
            }
        }

        error("No valid previous trading session found")
    }
private suspend fun getPreviousDayLevels(): PreviousDayLevels {
    val now = System.currentTimeMillis()

    val zone = java.time.ZoneId.of("America/New_York")
    val nyNow = java.time.Instant.ofEpochMilli(now)
        .atZone(zone)

    val todayBoundary = java.time.LocalDateTime
        .of(nyNow.toLocalDate(), java.time.LocalTime.of(17, 0))
        .atZone(zone)

    val currentSessionStart = if (nyNow >= todayBoundary) {
        todayBoundary
    } else {
        todayBoundary.minusDays(1)
    }

    val sessionStartMillis =
        currentSessionStart.toInstant().toEpochMilli()

    synchronized(marketChangeCache) {
        val cached = previousDayLevelsCache

        if (
            cached != null &&
            previousDayLevelsCacheSessionStart == sessionStartMillis &&
            now - previousDayLevelsCacheTime < PDH_PDL_CACHE_DURATION
        ) {
            return cached
        }
    }

    val freshLevels = fetchPreviousDayLevels()

    synchronized(marketChangeCache) {
        previousDayLevelsCache = freshLevels
        previousDayLevelsCacheTime = System.currentTimeMillis()
        previousDayLevelsCacheSessionStart = sessionStartMillis
    }

    return freshLevels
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

    if (
        results.size != 4 ||
        results.map { it.timeframe }.toSet() !=
            setOf("M15", "H1", "H4", "D1") ||
        results.any {
            it.signal !in listOf("BUY", "SELL", "WAIT")
        }
    ) {
        return "WAIT"
    }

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
    val responseCode = connection.responseCode

    check(responseCode == HttpURLConnection.HTTP_OK) {
        "Bybit HTTP error: $responseCode"
    }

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
require(c.length() >= 5) {
    "Incomplete candle data"
}
   val candleTime = c.getString(0).toLong()

// Проверка временной метки
if (candleTime <= 0L || candleTime > now) {
    continue
}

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
require(
    candles.zipWithNext().all { (previous, current) ->
        current.time > previous.time
    }
) {
    "Duplicated or unordered candles"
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
    highs.all { it.isFinite() && it > 0.0 } &&
    lows.all { it.isFinite() && it > 0.0 } &&
    closes.all { it.isFinite() && it > 0.0 } &&
    highs.indices.all { i ->
        highs[i] >= lows[i] &&
        highs[i] >= closes[i] &&
        lows[i] <= closes[i]
    }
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

           require(value.isFinite() && value > 0.0) {
    "Invalid ATR result"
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

require(ema.isFinite()) {
    "Invalid initial EMA"
}

result[period - 1] = ema

        for (i in period until values.size) {
            ema = values[i] * multiplier +
    ema * (1.0 - multiplier)

require(ema.isFinite()) {
    "Invalid EMA calculation"
}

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

val previousDayLevels = if (frame == "M15") {
    try {
        getPreviousDayLevels()
    } catch (e: Exception) {
        null
    }
} else {
    null
}

val turtleSoupResult = if (previousDayLevels != null) {
    detectTurtleSoup(
        candles = candles,
        pdh = previousDayLevels.pdh,
        pdl = previousDayLevels.pdl,
        atr = atrValue
    )
} else {
    TurtleSoupResult(
        signal = "WAIT",
        pdh = null,
        pdl = null,
        liquiditySweep = false,
        reason = "Previous day levels unavailable"
    )
}

val silverBulletResult =
    if (frame == "M15") {
        calculateSilverBullet(candles, atrValue)
    } else {
        SilverBulletResult(
            activeWindow = false,
            signal = "WAIT",
            liquiditySweep = false,
            displacement = false,
            fvg = false,
            entry = null,
            stopLoss = null,
            reason = "Silver Bullet is available on M15 only"
        )
    }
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
    ((price - periodLow) /
        (periodHigh - periodLow) * 100.0)
        .coerceIn(0.0, 100.0)
}

require(stochastic.isFinite()) {
    "Invalid Stochastic value"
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

// Начальное значение DX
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

// Начальный ADX
var adx = dxValues.take(period).average()

// Последующее сглаживание Уайлдера
for (i in period until dxValues.size) {
    adx = (adx * (period - 1) + dxValues[i]) / period
}

require(
    adx.isFinite() &&
    adx in 0.0..100.0 &&
    positiveDI.isFinite() &&
    negativeDI.isFinite() &&
    positiveDI in 0.0..100.0 &&
    negativeDI in 0.0..100.0
) {
    "Invalid ADX or DI values"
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

// EMA direction: one vote instead of four
if (ema9 > ema21) {
    buy++
} else if (ema9 < ema21) {
    sell++
}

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
// Silver Bullet direction (M15 only)
val silverBulletDirection =
    if (
        frame == "M15" &&
        silverBulletResult.activeWindow &&
        silverBulletResult.liquiditySweep &&
        silverBulletResult.displacement &&
        silverBulletResult.fvg &&
        silverBulletResult.entry != null &&
        silverBulletResult.stopLoss != null &&
        silverBulletResult.takeProfit != null &&
        silverBulletResult.signal in listOf("BUY", "SELL")
    ) {
        silverBulletResult.signal
    } else {
        "WAIT"
    }

// Turtle Soup direction (M15 only)
val turtleSoupDirection =
    if (
        frame == "M15" &&
        turtleSoupResult.liquiditySweep &&
        turtleSoupResult.signal in listOf("BUY", "SELL")
    ) {
        turtleSoupResult.signal
    } else {
        "WAIT"
    }

// Count strategy confirmation only once
when {
    silverBulletDirection != "WAIT" &&
        turtleSoupDirection != "WAIT" -> {
        if (silverBulletDirection == turtleSoupDirection) {
            when (silverBulletDirection) {
                "BUY" -> buy++
                "SELL" -> sell++
            }
        }
        // Opposite directions: no strategy vote
    }

    silverBulletDirection != "WAIT" -> {
        when (silverBulletDirection) {
            "BUY" -> buy++
            "SELL" -> sell++
        }
    }

    turtleSoupDirection != "WAIT" -> {
        when (turtleSoupDirection) {
            "BUY" -> buy++
            "SELL" -> sell++
        }
    }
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


val conflictingStrategies =
    silverBulletDirection != "WAIT" &&
    turtleSoupDirection != "WAIT" &&
    silverBulletDirection != turtleSoupDirection
val signal = when {
    highRiskNews ||
conflictingNews ||
conflictingStrategies -> "WAIT"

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
    adx < 25 -> 0.8
    else -> 1.0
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
require(signal in listOf("BUY", "SELL", "WAIT")) {
    "Invalid trading signal"
}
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
            wtiChange = wtiChange,
            turtleSoupSignal = turtleSoupResult.signal,
            turtleSoupEntry = turtleSoupResult.entry,
            turtleSoupStopLoss = turtleSoupResult.stopLoss,
            turtleSoupReason = turtleSoupResult.reason
        )
    }
private fun getSignalQuality(
    results: List<TimeframeResult>,
    signal: String
): String {

   if (
    signal !in listOf("BUY", "SELL") ||
    results.size != 4 ||
    results.map { it.timeframe }.toSet() !=
    setOf("M15", "H1", "H4", "D1") ||
    results.any { it.score !in 0..100 }
) {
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

   require(
    sl.isFinite() &&
    tp1.isFinite() &&
    tp2.isFinite() &&
    sl > 0.0 &&
    tp1 > 0.0 &&
    tp2 > 0.0
) {
    "Invalid calculated trade levels"
}

require(
    when (signal) {
        "BUY" -> sl < entry && tp1 > entry && tp2 > tp1
        "SELL" -> sl > entry && tp1 < entry && tp2 < tp1
        else -> true
    }
) {
    "Incorrect trade level direction"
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

    if (
    !risk.isFinite() ||
    !reward.isFinite() ||
    risk <= 0.0 ||
    reward <= 0.0
) {
    return 0.0
}

val ratio = reward / risk

return if (ratio.isFinite()) {
    ratio
} else {
    0.0
}
}
@Composable
fun GoldScreen() {

    var timeframe by remember { mutableStateOf("H1") }
    var analysis by remember { mutableStateOf<Analysis?>(null) }
    var lastAnalysisUpdate by remember {
    mutableStateOf(0L)
}
    var confirmedSignal by remember {
    mutableStateOf("WAIT")
}
    var timeframeResults by remember {
    mutableStateOf<List<TimeframeResult>>(emptyList())
}
    var livePrice by remember { mutableStateOf<Double?>(null) }
var isPriceFresh by remember {
    mutableStateOf(false)
}
    var analysisError by remember { mutableStateOf("") }
    var tickerError by remember { mutableStateOf("") }

    var loading by remember { mutableStateOf(true) }
    var isRunning by remember { mutableStateOf(true) }
LaunchedEffect(isRunning, lastAnalysisUpdate) {
    while (isRunning) {
        delay(1000)

        if (
            lastAnalysisUpdate > 0L &&
            System.currentTimeMillis() - lastAnalysisUpdate > 60000L
        ) {
            confirmedSignal = "WAIT"
            timeframeResults = emptyList()
            analysis = null
        }
    }
}
    var connectionStatus by remember { mutableStateOf("CONNECTING") }
    var lastUpdate by remember { mutableStateOf("--:--:--") }
    var economicNews by remember { mutableStateOf<List<EconomicNews>>(emptyList()) }
val isAnalysisFresh =
    lastAnalysisUpdate > 0L &&
    System.currentTimeMillis() - lastAnalysisUpdate <= 60000L

val effectiveSignal =
    if (isRunning && isPriceFresh && isAnalysisFresh) {
        confirmedSignal
    } else {
        "WAIT"
    }
val currentPrice = livePrice
val currentAtr = analysis?.atr
val signalQuality = getSignalQuality(
    timeframeResults,
    effectiveSignal
)
val tradeLevels = if (
    effectiveSignal != "WAIT" &&
    signalQuality != "WEAK" &&
    isPriceFresh &&
    isAnalysisFresh &&
    currentPrice != null &&
    currentAtr != null
) {
    calculateTradeLevels(
    effectiveSignal,
        currentPrice,
        currentAtr
    )
} else {
    null
}
val riskReward = tradeLevels?.let {
    calculateRiskReward(it, effectiveSignal)
}
val matchingScores = timeframeResults
    .filter { it.signal == effectiveSignal }
    .map { it.score }

val averageTimeframeScore =
    if (
        effectiveSignal != "WAIT" &&
        matchingScores.isNotEmpty()
    ) {
        matchingScores.average()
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

    // LIVE PRICE: независимое обновление каждые 2 секунды
LaunchedEffect(isRunning) {

    if (isRunning) {

        connectionStatus = "CONNECTING"

        while (true) {
            try {
                livePrice = getLivePrice()
isPriceFresh = true
connectionStatus = "LIVE"
tickerError = ""

                lastUpdate = SimpleDateFormat(
                    "HH:mm:ss",
                    Locale.getDefault()
                ).format(Date())

            } catch (e: Exception) {
    isPriceFresh = false
    connectionStatus = "OFFLINE"
    tickerError = e.message ?: "Connection error"
}

            loading = false
            delay(2000)
        }
    }
}

// TECHNICAL ANALYSIS: обновление каждые 15 секунд
LaunchedEffect(isRunning, timeframe, economicNews) {

    if (isRunning) {

        while (true) {
            try {
                val allAnalyses =
                    getMultiTimeframeAnalysis(economicNews)

                analysis = allAnalyses[timeframe]
                    ?: error("Selected timeframe analysis unavailable")

                timeframeResults =
                    listOf("M15", "H1", "H4", "D1").map { frame ->

                        val result = allAnalyses[frame]
                            ?: error("Missing analysis for $frame")

                        TimeframeResult(
                            timeframe = frame,
                            signal = result.signal,
                            score = result.score
                        )
                    }

                confirmedSignal =
    getConfirmedSignal(timeframeResults)

lastAnalysisUpdate = System.currentTimeMillis()
analysisError = ""

            } catch (e: Exception) {
    confirmedSignal = "WAIT"
    timeframeResults = emptyList()
    analysis = null
    lastAnalysisUpdate = 0L

    analysisError = e.message ?: "Analysis error"
}

            loading = false
            delay(15000)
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
                       "MAIN TREND: ${
    if (isRunning && isAnalysisFresh) {
        analysis?.mainTrend ?: "UNKNOWN"
    } else {
        "UNKNOWN"
    }
}",
                        color = when (analysis?.mainTrend) {
                            "BULLISH" -> Color(0xFF4CAF50)
                            "BEARISH" -> Color.Red
                            else -> Gold
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        effectiveSignal,
color = when (effectiveSignal) {
                            "BUY" -> Color(0xFF4CAF50)
                            "SELL" -> Color.Red
                            else -> Gold
                        },
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "Signal strength: ${
    if (effectiveSignal == "WAIT") 0 else analysis?.score ?: 0
}%",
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
Info(
    "Risk / Reward",
    if (approvedTradeLevels != null) riskReward else null
)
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
            // TURTLE SOUP CARD

            Spacer(Modifier.height(20.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = Panel
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {

                    Text(
                        "TURTLE SOUP SETUP",
                        color = Gold,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(12.dp))

                    if (timeframe != "M15") {

                        Text(
                            "Available only on M15 timeframe",
                            color = Grey
                        )

                    } else if (!isRunning || !isAnalysisFresh || analysis == null) {

                        Text(
                            "Waiting for fresh analysis",
                            color = Grey
                        )

                    } else {

                        val ts = analysis!!

                        Text(
                            "SIGNAL: ${ts.turtleSoupSignal}",
                            color = when (ts.turtleSoupSignal) {
                                "BUY" -> Color(0xFF4CAF50)
                                "SELL" -> Color.Red
                                else -> Gold
                            },
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(10.dp))

                        Text(
                            "Entry: ${
                                ts.turtleSoupEntry?.let {
                                    "%.2f".format(it)
                                } ?: "--"
                            }",
                            color = Color.White
                        )

                        Text(
                            "Stop Loss: ${
                                ts.turtleSoupStopLoss?.let {
                                    "%.2f".format(it)
                                } ?: "--"
                            }",
                            color = Color.White
                        )

                        Spacer(Modifier.height(8.dp))

                        Text(
                            ts.turtleSoupReason,
                            color = Grey,
                            fontSize = 12.sp
                        )
                    }
                }
            }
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
                               color = when (item.impact) {
    "BUY BIAS" -> Color(0xFF00C853)
    "SELL BIAS" -> Color(0xFFF44336)
    "HIGH RISK" -> Color(0xFFFF9800)
    else -> Grey
},
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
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
