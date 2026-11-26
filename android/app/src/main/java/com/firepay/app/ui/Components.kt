package com.firepay.app.ui

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.firepay.app.ai.Engine
import com.firepay.app.core.VoucherPayload
import com.firepay.app.core.rupees
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- buttons ----------

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 52.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = FP.Ink, disabledContainerColor = FP.Ink.copy(alpha = 0.35f), disabledContentColor = Color.White),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp))
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 52.dp),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, if (enabled) FP.Ink else FP.Rule),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = FP.Paper, contentColor = FP.Ink),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = TextStyle(fontFamily = BodyFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp))
    }
}

// ---------- engine chip: every AI step says where it ran ----------

@Composable
fun EngineChip(engine: Engine, ms: Long?, modifier: Modifier = Modifier) {
    val (label, color, icon) = when (engine) {
        Engine.ON_DEVICE -> Triple("On this phone", FP.Device, Icons.Outlined.PhoneAndroid)
        Engine.IN_CLOUD -> Triple("In the cloud", FP.Cloud, Icons.Outlined.Cloud)
        Engine.RULES -> Triple("Local rules", FP.Rules, Icons.Outlined.Checklist)
    }
    Row(
        modifier
            .background(color.copy(alpha = 0.1f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = BodyFamily)
        if (ms != null) Text("$ms ms", color = color.copy(alpha = 0.75f), fontSize = 12.sp, fontFamily = BodyFamily)
    }
}

// ---------- the slip ----------

enum class SlipCopy { BUYER, SHOP }

/** Ruled bill-book paper with a perforated tear-off edge along the bottom. */
private class PerforatedShape(private val radius: Dp, private val step: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }
        val s = with(density) { step.toPx() }
        val paper = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
        val holes = Path().apply {
            var x = s / 2
            while (x < size.width) {
                addOval(Rect(center = Offset(x, size.height), radius = r))
                x += s
            }
        }
        return Outline.Generic(Path.combine(PathOperation.Difference, paper, holes))
    }
}

private val SlipEdge = PerforatedShape(5.dp, 16.dp)
private val slipDate = SimpleDateFormat("d MMM, hh:mm a", Locale("en", "IN"))

fun slipTime(ms: Long): String = slipDate.format(Date(ms)).replace("AM", "am").replace("PM", "pm")

@Composable
fun VoucherSlip(
    p: VoucherPayload,
    copy: SlipCopy,
    modifier: Modifier = Modifier,
    stamp: (@Composable () -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val paper = if (copy == SlipCopy.BUYER) FP.Chit else FP.Dupe
    val line = (if (copy == SlipCopy.BUYER) FP.ChitEdge else FP.DupeEdge).copy(alpha = 0.7f)
    Box(
        modifier
            .fillMaxWidth()
            .clip(SlipEdge)
            .background(paper)
            .drawBehind {
                val gap = 32.dp.toPx()
                var y = gap
                while (y < size.height) {
                    drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    y += gap
                }
                val margin = FP.Stamp.copy(alpha = 0.55f)
                drawLine(margin, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height), strokeWidth = 1.dp.toPx())
                drawLine(margin, Offset(4.dp.toPx(), 0f), Offset(4.dp.toPx(), size.height), strokeWidth = 1.dp.toPx())
            }
            .padding(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 26.dp),
    ) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("No. ${p.seq.toString().padStart(4, '0')}", color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily, fontWeight = FontWeight.Medium)
                Text(slipTime(p.ts), color = FP.Muted, fontSize = 14.sp, fontFamily = BodyFamily)
            }
            Spacer(Modifier.height(10.dp))
            SlipRow("To", p.payee.name.ifBlank { "Not named yet" }, bold = true)
            SlipRow("From", p.payer.name)
            Spacer(Modifier.height(6.dp))
            Text(rupees(p.amt), style = FpText.amount(66.sp))
            if (p.note.isNotBlank()) Text(p.note, color = FP.Ink, fontSize = 17.sp, fontFamily = BodyFamily)
            if (footer != null) {
                Spacer(Modifier.height(12.dp))
                footer()
            }
        }
        if (stamp != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 34.dp)) { stamp() }
    }
}

@Composable
private fun SlipRow(label: String, value: String, bold: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = FP.Muted, fontSize = 16.sp, fontFamily = BodyFamily, modifier = Modifier.width(56.dp))
        Text(value, color = FP.Ink, fontSize = 17.sp, fontFamily = BodyFamily, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
    }
}

// ---------- the rubber stamp: the app's one motion moment ----------

@Composable
fun Stamp(text: String, bad: Boolean = false) {
    val color = if (bad) FP.Stamp else FP.Ink
    val context = LocalContext.current
    val still = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val scale = remember { Animatable(if (still) 1f else 1.9f) }
    val alpha = remember { Animatable(if (still) 0.88f else 0f) }
    LaunchedEffect(text) {
        if (still) return@LaunchedEffect
        scale.snapTo(1.9f)
        alpha.snapTo(0f)
        kotlinx.coroutines.coroutineScope {
            launch { scale.animateTo(1f, tween(380, easing = CubicBezierEasing(0.2f, 1.4f, 0.4f, 1f))) }
            launch { alpha.animateTo(0.88f, tween(160)) }
        }
    }
    Text(
        text,
        color = color,
        style = TextStyle(fontFamily = DisplayFamily, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, lineHeight = 24.sp),
        modifier = Modifier
            .graphicsLayer {
                rotationZ = -7f
                scaleX = scale.value
                scaleY = scale.value
                this.alpha = alpha.value
            }
            .drawBehind {
                val w = 1.5.dp.toPx()
                val corner = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
                drawRoundRect(color, cornerRadius = corner, style = Stroke(w))
                val inset = 3.dp.toPx()
                drawRoundRect(
                    color,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2, size.height - inset * 2),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                    style = Stroke(w),
                )
            }
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

// ---------- QR ----------

fun qrBitmap(value: String, ink: Int = 0xFF1C3478.toInt()): ImageBitmap {
    val m = QRCodeWriter().encode(
        value,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"),
    )
    val px = IntArray(m.width * m.height) { i -> if (m[i % m.width, i / m.width]) ink else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun QrImage(value: String, size: Dp, label: String, modifier: Modifier = Modifier) {
    val bmp = remember(value) { qrBitmap(value) }
    Image(
        bmp,
        contentDescription = label,
        filterQuality = FilterQuality.None,
        modifier = modifier
            .size(size)
            .background(FP.Paper, RoundedCornerShape(14.dp))
            .border(1.dp, FP.Rule, RoundedCornerShape(14.dp))
            .padding(12.dp),
    )
}

// ---------- small pieces ----------

@Composable
fun Panel(modifier: Modifier = Modifier, borderColor: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(FP.Paper, RoundedCornerShape(14.dp))
            .then(if (borderColor != null) Modifier.border(2.dp, borderColor, RoundedCornerShape(14.dp)) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column {
        Text(title, style = FpText.display)
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = FP.Muted, fontSize = 17.sp, fontFamily = BodyFamily, lineHeight = 24.sp)
        }
    }
}
