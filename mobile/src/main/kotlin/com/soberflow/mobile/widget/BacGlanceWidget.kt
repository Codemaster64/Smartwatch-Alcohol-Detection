package com.soberflow.mobile.widget

import android.content.Context
import android.content.Intent
import android.graphics.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.mobile.ui.MainActivity
import com.soberflow.mobile.ui.QuickAddBottomSheetActivity
import com.soberflow.shared.model.CalcSnapshot
import com.soberflow.shared.model.CurvePoint

private val AmberColor = Color(0xFFF5A623)
private val TealColor = Color(0xFF149A9B)
private val SlateBg = Color(0xFF1B1F25)
private val CardBg = Color(0xFF262B33)
private val TextPrimary = Color(0xFFF5F7FA)
private val TextMuted = Color(0xFFA0A8B3)

val PRESET_PARAM_KEY = ActionParameters.Key<String>("preset_id")

class BacGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BacGlanceWidget()
}

class QuickAddGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickAddGlanceWidget()
}

/**
 * Fully resizable home screen widget adapting smoothly across 1x1, 2x1, 4x1, 2x2, 4x2, and 4x4+.
 */
class BacGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override val previewSizeMode: SizeMode = SizeMode.Responsive(
        setOf(DpSize(70.dp, 70.dp), DpSize(180.dp, 110.dp), DpSize(300.dp, 180.dp))
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = MobileSessionRepository.currentSnapshot(context)
        val curve = MobileSessionRepository.currentCurve(context)
        // Decode chart bitmap once prior to provideContent to avoid duplicating RemoteViews memory
        val chartBitmap = renderDualCurveBitmap(curve, widthPx = 560, heightPx = 190)

        provideContent {
            val size = LocalSize.current
            GlanceTheme {
                when {
                    // 1x1 Tiny Square
                    size.width < 110.dp && size.height < 110.dp ->
                        TinyBacTile(context, snap)

                    // 2x1 Compact Pill
                    size.width < 240.dp && size.height < 110.dp ->
                        CompactBacAndBeerRow(context, snap)

                    // 4x1 Wide Shortcut Strip
                    size.width >= 240.dp && size.height < 110.dp ->
                        WideQuickAddStrip(context, snap)

                    // 2x2 Medium Square
                    size.width < 240.dp && size.height >= 110.dp ->
                        MediumDualCard(context, snap)

                    // 4x2 Wide Dual Card + All 4 Buttons
                    size.height < 230.dp ->
                        WideDualCardAndButtons(context, snap)

                    // 4x4+ Full Dashboard with Live Dual Curve Chart
                    else ->
                        FullDashboardWidget(context, snap, chartBitmap)
                }
            }
        }
    }
}

/**
 * Standalone 1x1 "+ Add" widget that pairs cleanly beside a 1x1 BAC readout badge.
 */
class QuickAddGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(ColorProvider(TealColor))
                    .cornerRadius(20.dp)
                    .clickable(actionStartActivity(Intent(context, QuickAddBottomSheetActivity::class.java))),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("+", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 26.sp, fontWeight = FontWeight.Bold))
                    Text("Add", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 12.sp, fontWeight = FontWeight.Medium))
                }
            }
        }
    }
}

@Composable
private fun TinyBacTile(context: Context, snap: CalcSnapshot) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(if (snap.isActiveSession) AmberColor else SlateBg))
            .cornerRadius(20.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        val fg = if (snap.isActiveSession) Color.Black else TextPrimary
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(fg), fontSize = 17.sp, fontWeight = FontWeight.Bold))
            Text(snap.trend.name.lowercase().replaceFirstChar { it.uppercase() }, style = TextStyle(color = ColorProvider(fg), fontSize = 10.sp))
        }
    }
}

@Composable
private fun CompactBacAndBeerRow(context: Context, snap: CalcSnapshot) {
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(SlateBg))
            .cornerRadius(20.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = GlanceModifier.defaultWeight()
                .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        ) {
            Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(AmberColor), fontSize = 20.sp, fontWeight = FontWeight.Bold))
            Text("Watch ${snap.formattedHrDelta()}", style = TextStyle(color = ColorProvider(TealColor), fontSize = 11.sp))
        }
        PillActionButton("+Beer", AmberColor, Color.Black, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "BEER")))
    }
}

@Composable
private fun WideQuickAddStrip(context: Context, snap: CalcSnapshot) {
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(SlateBg))
            .cornerRadius(20.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = GlanceModifier.padding(end = 8.dp)
                .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        ) {
            Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(AmberColor), fontSize = 18.sp, fontWeight = FontWeight.Bold))
            Text(snap.formattedSoberCountdown(), style = TextStyle(color = ColorProvider(TextMuted), fontSize = 10.sp))
        }
        Row(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.End) {
            PillActionButton("+Beer", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "BEER")))
            Spacer(GlanceModifier.width(4.dp))
            PillActionButton("+Wine", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "WINE")))
            Spacer(GlanceModifier.width(4.dp))
            PillActionButton("+Shot", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "SHOT")))
            Spacer(GlanceModifier.width(4.dp))
            PillActionButton("+Cstm", TealColor, Color.Black, actionStartActivity(Intent(context, QuickAddBottomSheetActivity::class.java)))
        }
    }
}

@Composable
private fun MediumDualCard(context: Context, snap: CalcSnapshot) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(SlateBg))
            .cornerRadius(22.dp)
            .padding(12.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth()
                .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        ) {
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text("Calc", style = TextStyle(color = ColorProvider(TextMuted), fontSize = 11.sp))
                Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(AmberColor), fontSize = 22.sp, fontWeight = FontWeight.Bold))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Watch", style = TextStyle(color = ColorProvider(TextMuted), fontSize = 11.sp))
                Text(snap.formattedHrDelta(), style = TextStyle(color = ColorProvider(TealColor), fontSize = 16.sp, fontWeight = FontWeight.Bold))
            }
        }
        Text("Sober ${snap.formattedSoberCountdown()} · ${snap.divergence.label}", style = TextStyle(color = ColorProvider(TextMuted), fontSize = 11.sp))
        Spacer(GlanceModifier.defaultWeight())
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Box(modifier = GlanceModifier.defaultWeight()) {
                PillActionButton("+Beer", AmberColor, Color.Black, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "BEER")))
            }
            Spacer(GlanceModifier.width(6.dp))
            Box(modifier = GlanceModifier.defaultWeight()) {
                PillActionButton("+Custom", TealColor, Color.Black, actionStartActivity(Intent(context, QuickAddBottomSheetActivity::class.java)))
            }
        }
    }
}

@Composable
private fun WideDualCardAndButtons(context: Context, snap: CalcSnapshot) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(SlateBg))
            .cornerRadius(22.dp)
            .padding(12.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth()
                .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        ) {
            Box(
                modifier = GlanceModifier.defaultWeight().background(ColorProvider(AmberColor)).cornerRadius(14.dp).padding(10.dp)
            ) {
                Column {
                    Text("Calc · ${snap.formattedSoberCountdown()}", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 11.sp))
                    Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(Color.Black), fontSize = 22.sp, fontWeight = FontWeight.Bold))
                }
            }
            Spacer(GlanceModifier.width(8.dp))
            Box(
                modifier = GlanceModifier.defaultWeight().background(ColorProvider(TealColor)).cornerRadius(14.dp).padding(10.dp)
            ) {
                Column {
                    Text("Watch · ${snap.divergence.label}", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 11.sp))
                    Text(snap.formattedHrDelta(), style = TextStyle(color = ColorProvider(Color.Black), fontSize = 22.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
        Spacer(GlanceModifier.height(10.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            PillActionButton("+Beer", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "BEER")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Wine", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "WINE")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Shot", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "SHOT")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Custom", CardBg, AmberColor, actionStartActivity(Intent(context, QuickAddBottomSheetActivity::class.java)))
        }
    }
}

@Composable
private fun FullDashboardWidget(context: Context, snap: CalcSnapshot, chartBitmap: Bitmap) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(SlateBg))
            .cornerRadius(24.dp)
            .padding(14.dp)
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SoberFlow", style = TextStyle(color = ColorProvider(TextPrimary), fontSize = 16.sp, fontWeight = FontWeight.Bold))
            Spacer(GlanceModifier.defaultWeight())
            val toggleText = when {
                !snap.isActiveSession -> "Start"
                snap.isDrinkingActive -> "Done"
                else -> "End"
            }
            PillActionButton(toggleText, AmberColor, Color.Black, actionRunCallback<ToggleSessionAction>())
        }
        Spacer(GlanceModifier.height(8.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Box(modifier = GlanceModifier.defaultWeight().background(ColorProvider(AmberColor)).cornerRadius(14.dp).padding(10.dp)) {
                Column {
                    Text("Calc", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 11.sp))
                    Text(snap.formattedPromille(), style = TextStyle(color = ColorProvider(Color.Black), fontSize = 24.sp, fontWeight = FontWeight.Bold))
                    Text("Sober ${snap.formattedSoberCountdown()}", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 10.sp))
                }
            }
            Spacer(GlanceModifier.width(8.dp))
            Box(modifier = GlanceModifier.defaultWeight().background(ColorProvider(TealColor)).cornerRadius(14.dp).padding(10.dp)) {
                Column {
                    Text("Watch", style = TextStyle(color = ColorProvider(Color.Black), fontSize = 11.sp))
                    Text(snap.formattedHrDelta(), style = TextStyle(color = ColorProvider(Color.Black), fontSize = 24.sp, fontWeight = FontWeight.Bold))
                    Text(snap.divergence.label, style = TextStyle(color = ColorProvider(Color.Black), fontSize = 10.sp))
                }
            }
        }
        Spacer(GlanceModifier.height(8.dp))
        Image(
            provider = ImageProvider(chartBitmap),
            contentDescription = "Calc vs Watch dual curve",
            modifier = GlanceModifier.fillMaxWidth().defaultWeight()
                .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
        )
        Spacer(GlanceModifier.height(8.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            PillActionButton("+Beer", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "BEER")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Wine", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "WINE")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Shot", CardBg, TextPrimary, actionRunCallback<QuickAddDrinkAction>(actionParametersOf(PRESET_PARAM_KEY to "SHOT")))
            Spacer(GlanceModifier.width(6.dp))
            PillActionButton("+Custom", CardBg, AmberColor, actionStartActivity(Intent(context, QuickAddBottomSheetActivity::class.java)))
        }
    }
}

@Composable
private fun PillActionButton(label: String, bg: Color, fg: Color, action: androidx.glance.action.Action) {
    Box(
        modifier = GlanceModifier
            .background(ColorProvider(bg))
            .cornerRadius(12.dp)
            .clickable(action)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = TextStyle(color = ColorProvider(fg), fontSize = 12.sp, fontWeight = FontWeight.Bold))
    }
}

class QuickAddDrinkAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val presetId = parameters[PRESET_PARAM_KEY] ?: "BEER"
        MobileSessionRepository.logPresetDrink(context, presetId)
    }
}

class ToggleSessionAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        MobileSessionRepository.startOrToggleSession(context)
    }
}

private fun renderDualCurveBitmap(curve: List<CurvePoint>, widthPx: Int, heightPx: Int): Bitmap {
    val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(android.graphics.Color.parseColor("#22262E"))

    if (curve.size < 2) return bmp

    val pad = 16f
    val w = widthPx - pad * 2
    val h = heightPx - pad * 2
    val maxBac = (curve.maxOfOrNull { it.calcPromille } ?: 0.5).coerceAtLeast(0.5)

    val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.parseColor("#F5A623")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    val tealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.parseColor("#149A9B")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    val calcPath = Path()
    val watchPath = Path()
    var watchStarted = false

    curve.forEachIndexed { i, pt ->
        val x = pad + (i.toFloat() / (curve.size - 1)) * w
        val yCalc = pad + h - (pt.calcPromille / maxBac).toFloat().coerceIn(0f, 1f) * h
        if (i == 0) calcPath.moveTo(x, yCalc) else calcPath.lineTo(x, yCalc)

        pt.watchHrDelta?.let { hr ->
            val norm = ((hr + 2.0) / 22.0).toFloat().coerceIn(0f, 1f)
            val yWatch = pad + h - norm * h
            if (!watchStarted) {
                watchPath.moveTo(x, yWatch)
                watchStarted = true
            } else {
                watchPath.lineTo(x, yWatch)
            }
        }
    }

    c.drawPath(calcPath, amberPaint)
    if (watchStarted) c.drawPath(watchPath, tealPaint)
    return bmp
}
