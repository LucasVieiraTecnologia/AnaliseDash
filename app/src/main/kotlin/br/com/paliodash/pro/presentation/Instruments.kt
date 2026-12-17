package br.com.paliodash.pro.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import br.com.paliodash.pro.domain.*
import java.util.Locale
import kotlin.math.*

private val mint = Color(0xFF50F2C2)
private val blue = Color(0xFF77C5FF)
private val gold = Color(0xFFFFCA72)
private val danger = Color(0xFFFF7A70)
private val criticalTile = Color(0xFF3E181E)
private val attentionTile = Color(0xFF342712)
private val track = Color(0xFF314459)
private val tile = RoundedCornerShape(18.dp)
private val pt = Locale.forLanguageTag("pt-BR")

@Composable
internal fun InstrumentsPanel(data: Instruments, driving: Boolean, compact: Boolean = false, driveHeight: Dp = 239.dp, face: Face = Face.ARC) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val wide = widePanel(maxWidth.value, scale)
        val narrow = maxWidth.value < 275 * scale
        val height = when {
            compact && wide -> 154.dp
            driving && wide -> driveHeight
            driving -> 257.dp
            wide -> 190.dp
            else -> 204.dp
        } * scale.coerceAtLeast(1f)
        if (face == Face.GT && !narrow) {
            GTPanel(data, wide, if (wide) height else height + 94.dp * scale.coerceAtLeast(1f))
            return@BoxWithConstraints
        }
        val gap = Arrangement.spacedBy(10.dp)
        @Composable fun speed(m: Modifier) {
            if (face == Face.ARC) Dial(data.speed, data.gps, m)
            else DigitalSpeed(data, face == Face.ECO, m)
        }
        val volts = remember(data.voltage) { data.voltage?.let { String.format(pt, "%.1f", it) } }
        val tempTone = temperatureTone(data.temperature)
        val voltTone = voltageTone(data.voltage, data.rpm)
        @Composable fun ColumnScope.engine() {
            Meter("Rotação", data.rpm?.toString(), "rpm", gaugeFill(data.rpm?.toDouble(), 0, 7000),
                blue, Modifier.fillMaxWidth().weight(1f), compact && wide)
            @Composable fun temp(m: Modifier) = Meter(if (compact && wide) "Motor" else "Arrefecimento", data.temperature?.toString(), "°C",
                gaugeFill(data.temperature?.toDouble(), 40, 120), gold, m, compact && wide, tempTone)
            @Composable fun voltage(m: Modifier) = Meter("Tensão", volts, "V",
                gaugeFill(data.voltage, 10, 16), mint, m, compact && wide, voltTone)
            if (!wide && narrow) {
                temp(Modifier.fillMaxWidth().weight(1f))
                voltage(Modifier.fillMaxWidth().weight(1f))
            } else Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = gap) {
                temp(Modifier.weight(1f).fillMaxHeight())
                voltage(Modifier.weight(1f).fillMaxHeight())
            }
        }
        if (wide) Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = gap) {
            speed(Modifier.weight(.86f).fillMaxHeight())
            Column(Modifier.weight(1.14f).fillMaxHeight(), verticalArrangement = gap) { engine() }
        } else Column(verticalArrangement = gap) {
            speed(Modifier.fillMaxWidth().height(height))
            Column(Modifier.fillMaxWidth().height((if (narrow) 300.dp else 198.dp) * scale.coerceAtLeast(1f)),
                verticalArrangement = gap) { engine() }
        }
    }
}

@Composable
private fun Dial(speed: Int?, gps: Boolean, modifier: Modifier) {
    val fill = gaugeFill(speed?.toDouble(), 0, 220)
    val ink = if (gps) blue else mint
    BoxWithConstraints(modifier.background(Color(0xFF102431), tile).drawWithCache {
        val diameter = min(size.width * .94f, size.height * 1.03f)
        val c = Offset(size.width / 2, size.height * .565f)
        val radius = diameter / 2
        val origin = c - Offset(radius, radius)
        val bounds = Size(diameter, diameter)
        val stroke = Stroke(diameter * .034f, cap = StrokeCap.Round)
        val ticks = (0..44).map {
            val angle = Math.toRadians(140.0 + it * 260.0 / 44)
            val dir = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            (c + dir * (radius * .91f)) to (c + dir * (radius * if (it % 4 == 0) .81f else .86f))
        }
        onDrawBehind {
            drawArc(track,140f,260f,false,origin,bounds,style=stroke)
            if (fill > 0) {
                drawArc(ink,140f,260f*fill,false,origin,bounds,style=stroke)
                val theta = Math.toRadians(140.0 + 260.0 * fill)
                val tip = c + Offset(cos(theta).toFloat(), sin(theta).toFloat()) * radius
                drawCircle(ink.copy(alpha=.23f), diameter*.045f,tip)
                drawCircle(Color.White, diameter*.016f,tip)
            }
            ticks.forEachIndexed { i, line ->
                drawLine(if (i < fill*44) ink else Color(0xFF658298),line.first,line.second,if (i%4==0) 2.dp.toPx() else 1.dp.toPx())
            }
        }
    }, contentAlignment = Alignment.Center) {
        val d = minOf(maxWidth.value * .94f, maxHeight.value * 1.03f) / LocalDensity.current.fontScale
        val number = (d * .31f).sp
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.offset(y = maxHeight * .06f)) {
            Text(speed?.toString() ?: "—", fontWeight = FontWeight.Black, fontSize = number,
                lineHeight = number, color = Color.White, maxLines = 1)
            Text(if (gps) "GPS  ·  km/h" else "km/h", color = ink, fontWeight = FontWeight.Bold,
                fontSize = (d*.078f).coerceIn(12f,20f).sp, maxLines = 1)
        }
    }
}

@Composable
private fun Meter(
    label: String,
    number: String?,
    unit: String,
    fraction: Float,
    color: Color,
    modifier: Modifier,
    small: Boolean,
    tone: GaugeTone = GaugeTone.NORMAL,
) {
    val surfaceColor = when (tone) {
        GaugeTone.CRITICAL -> criticalTile
        GaugeTone.ATTENTION -> attentionTile
        GaugeTone.NORMAL -> MaterialTheme.colorScheme.surfaceContainer
    }
    val accentColor = when (tone) {
        GaugeTone.CRITICAL -> danger
        GaugeTone.ATTENTION -> gold
        GaugeTone.NORMAL -> color
    }
    val valueColor = when (tone) {
        GaugeTone.CRITICAL -> danger
        GaugeTone.ATTENTION -> gold
        GaugeTone.NORMAL -> Color.Unspecified
    }
    Column(modifier.background(surfaceColor, tile)
        .padding(horizontal = if (small) 10.dp else 13.dp), verticalArrangement = Arrangement.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (tone == GaugeTone.CRITICAL) danger else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val size = if (small) 23.sp else 28.sp
            Text(number ?: "—", fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
            Text(unit, Modifier.padding(start = 5.dp), color = accentColor, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(if (small) 3.dp else 6.dp))
        Canvas(Modifier.fillMaxWidth().height(5.dp)) {
            val count = if (unit == "rpm") 28 else 14
            val step = size.width / count
            repeat(count) { i ->
                val origin = Offset(i * step, 0f)
                val width = step * .77f
                drawRect(track, origin, Size(width, size.height))
                val part = (fraction * count - i).coerceIn(0f, 1f)
                if (part > 0) drawRect(accentColor, origin, Size(width * part, size.height))
            }
        }
    }
}

@Composable
private fun DigitalSpeed(data: Instruments, eco: Boolean, modifier: Modifier) {
    val accent = if (eco) mint else blue
    val base = if (eco) Color(0xFF103C37) else Color(0xFF133657)
    BoxWithConstraints(modifier.background(Brush.linearGradient(listOf(base,Color(0xFF0A192B))),tile),
        contentAlignment = Alignment.Center) {
        val scale = LocalDensity.current.fontScale
        val size = (minOf(maxHeight.value*.54f,maxWidth.value*.41f)/scale).sp
        val width = maxWidth
        Canvas(Modifier.fillMaxSize()) {
            val step = 11.dp.toPx()
            repeat(6) { i ->
                val x = this.size.width - step*(i+1)
                drawLine(accent.copy(alpha=.17f),Offset(x,step*1.3f),Offset(x-step*.5f,step*2.1f),3.dp.toPx())
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (data.gps) "GPS" else if (eco) "ECO" else "VELOCIDADE",
                color = accent, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, style = MaterialTheme.typography.labelSmall)
            Text(data.speed?.toString() ?: "—",fontWeight = FontWeight.Black,color = Color.White,
                fontSize = size,lineHeight = size,maxLines = 1)
            Text("km/h",fontWeight = FontWeight.Bold,color = accent,fontSize = (width.value/16).coerceIn(13f,20f).sp)
        }
    }
}

@Composable
private fun GTPanel(data: Instruments, wide: Boolean, height: Dp) {
    val accent = Color(0xFF60F3DA)
    val scale = LocalDensity.current.fontScale
    val compact = height.value / scale < 205
    val rpm = gaugeFill(data.rpm?.toDouble(), 0, 7000)
    val volts = remember(data.voltage) { data.voltage?.let { String.format(pt, "%.1f", it) } }
    val tempTone = temperatureTone(data.temperature)
    val voltTone = voltageTone(data.voltage, data.rpm)
    Column(Modifier.fillMaxWidth().height(height)
        .background(Brush.verticalGradient(listOf(Color(0xFF153146), Color(0xFF0B1927))), tile)
        .padding(horizontal = 15.dp, vertical = if (compact) 6.dp else 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("GT   × 1000", fontWeight = FontWeight.Black, color = accent, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Text("${data.rpm ?: "—"} rpm", color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium)
        }
        Canvas(Modifier.fillMaxWidth().height(if (compact) 19.dp else 32.dp)) {
            val step = size.width / 57
            val ink = Brush.horizontalGradient(listOf(accent, blue, gold))
            repeat(56) { i ->
                val x = (i + .35f) * step
                val top = size.height * (.58f - .53f * i / 55f)
                val bottom = size.height - if ((i + 1) % 8 == 0) 0f else size.height * .15f
                val start = Offset(x, bottom)
                val end = Offset(x + step * .45f, top)
                drawLine(Color(0xFF3C5368), start, end, step * .7f)
                val lit = (rpm * 56 - i).coerceIn(0f, 1f)
                if (lit > 0) drawLine(ink, start, start + (end - start) * lit, step * .7f)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            (0..7).forEach { Text(it.toString(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        @Composable fun speed(modifier: Modifier) {
            BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
                val font = (minOf(maxWidth.value * .43f, maxHeight.value * .68f) / scale).sp
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(data.speed?.toString() ?: "—", fontSize = font, lineHeight = font,
                        fontWeight = FontWeight.Black, maxLines = 1, color = Color.White)
                    Text(if (data.gps) "GPS  ·  km/h" else "km/h", color = accent, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        @Composable fun readout(label: String, value: String?, unit: String, tint: Color, tone: GaugeTone, modifier: Modifier) {
            val labelTint = when (tone) {
                GaugeTone.CRITICAL -> danger
                GaugeTone.ATTENTION -> gold
                GaugeTone.NORMAL -> tint
            }
            val numberColor = when (tone) {
                GaugeTone.CRITICAL -> danger
                GaugeTone.ATTENTION -> gold
                GaugeTone.NORMAL -> Color.Unspecified
            }
            val pill = when (tone) {
                GaugeTone.CRITICAL -> Modifier.background(criticalTile, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
                GaugeTone.ATTENTION -> Modifier.background(attentionTile, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
                GaugeTone.NORMAL -> Modifier
            }
            Column(modifier.then(pill), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(label, color = labelTint, style = MaterialTheme.typography.labelMedium)
                Text("${value ?: "—"} $unit", color = numberColor, fontWeight = FontWeight.SemiBold,
                    fontSize = if (compact || !wide) 21.sp else 25.sp, maxLines = 1)
            }
        }
        if (wide) Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            readout("Motor", data.temperature?.toString(), "°C", gold, tempTone, Modifier.weight(1f))
            speed(Modifier.weight(1.65f).fillMaxHeight())
            readout("Tensão", volts, "V", blue, voltTone, Modifier.weight(1f))
        } else {
            speed(Modifier.weight(1f).fillMaxWidth())
            Row(Modifier.fillMaxWidth()) {
                readout("Motor", data.temperature?.toString(), "°C", gold, tempTone, Modifier.weight(1f))
                readout("Tensão", volts, "V", blue, voltTone, Modifier.weight(1f))
            }
        }
    }
}
