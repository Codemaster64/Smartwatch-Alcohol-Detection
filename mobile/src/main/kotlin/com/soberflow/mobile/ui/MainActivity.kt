package com.soberflow.mobile.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.mobile.data.OvernightRecoveryEntity
import com.soberflow.mobile.data.SoberFlowDatabase
import com.soberflow.mobile.health.HealthConnectRecoveryWorker
import com.soberflow.shared.calc.BacCalculator
import com.soberflow.shared.model.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Schedule daily morning Health Connect recovery backfill
        val morningWork = PeriodicWorkRequestBuilder<HealthConnectRecoveryWorker>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "soberflow_morning_recovery", ExistingPeriodicWorkPolicy.KEEP, morningWork
        )

        setContent {
            SoberFlowTheme {
                SoberFlowMainApp()
            }
        }
    }
}

@Composable
private fun SoberFlowMainApp() {
    val context = LocalContext.current
    val rev by MobileSessionRepository.revision.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    var snap by remember { mutableStateOf<CalcSnapshot?>(null) }
    var curve by remember { mutableStateOf<List<CurvePoint>>(emptyList()) }
    var drinks by remember { mutableStateOf<List<DrinkTap>>(emptyList()) }
    var recoveries by remember { mutableStateOf<List<OvernightRecoveryEntity>>(emptyList()) }

    LaunchedEffect(rev) {
        snap = MobileSessionRepository.currentSnapshot(context)
        curve = MobileSessionRepository.currentCurve(context)
        drinks = MobileSessionRepository.getActiveDrinks(context).reversed()
        recoveries = SoberFlowDatabase.get(context).dao().getRecentRecoveries()
    }

    Scaffold(
        containerColor = CharcoalBg,
        bottomBar = {
            NavigationBar(containerColor = SlateSurface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.MonitorHeart, "Live") }, label = { Text("Live") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.BarChart, "Calibrate") }, label = { Text("Calibrate") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.LocalBar, "Presets") }, label = { Text("Presets") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, "Settings") }, label = { Text("Settings") })
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                0 -> LiveDashboardTab(snap, curve, drinks)
                1 -> CalibrationHistoryTab(recoveries)
                2 -> PresetsEditorTab()
                3 -> SettingsProfileTab()
            }
        }
    }
}

@Composable
private fun LiveDashboardTab(
    snap: CalcSnapshot?,
    curve: List<CurvePoint>,
    drinks: List<DrinkTap>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presets = remember { MobileSessionRepository.getPresets(context) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("SoberFlow", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                val active = snap?.isActiveSession == true
                val drinking = snap?.isDrinkingActive == true
                Button(
                    onClick = { scope.launch { MobileSessionRepository.startOrToggleSession(context) } },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (active) AmberAccent else SlateCard,
                        contentColor = if (active) Color.Black else Color.White
                    )
                ) {
                    Text(
                        when {
                            !active -> "Start Session"
                            drinking -> "Session Active · Done"
                            else -> "Wind-Down · End"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Side-by-side Amber Calc vs Teal Watch cards
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    color = AmberAccent
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Calc", color = Color.Black.copy(alpha = 0.75f), fontWeight = FontWeight.Medium)
                        Text(snap?.formattedPromille() ?: "0.00‰", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        Text("Sober in ${snap?.formattedSoberCountdown() ?: "0m"}", fontSize = 12.sp, color = Color.Black)
                    }
                }
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    color = TealAccent
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Watch", color = Color.Black.copy(alpha = 0.75f), fontWeight = FontWeight.Medium)
                        Text(snap?.formattedHrDelta() ?: "--", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        Text(snap?.divergence?.label ?: "Waiting", fontSize = 12.sp, color = Color.Black)
                    }
                }
            }
        }

        // Dual-Curve Graph
        item {
            Surface(shape = RoundedCornerShape(20.dp), color = SlateSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("● Calculator", color = AmberAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("● Watch Heart Rate", color = TealAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    DualCurveCanvas(curve = curve, drinks = drinks, modifier = Modifier.fillMaxWidth().height(160.dp))
                }
            }
        }

        // 4 Quick-Add Shortcuts
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { preset ->
                    Button(
                        onClick = { scope.launch { MobileSessionRepository.logPresetDrink(context, preset.id) } },
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SlateCard, contentColor = Color.White),
                        contentPadding = PaddingValues(4.dp)
                    ) {
                        Text("+${preset.label}", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Button(
                    onClick = { context.startActivity(Intent(context, QuickAddBottomSheetActivity::class.java)) },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SlateCard, contentColor = AmberAccent),
                    contentPadding = PaddingValues(4.dp)
                ) {
                    Text("+Custom", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }

        // Logged drinks timeline with -15m backdate & delete
        if (drinks.isNotEmpty()) {
            item {
                Text("Tonight's Drinks", style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
            items(drinks, key = { it.id }) { d ->
                Surface(shape = RoundedCornerShape(14.dp), color = SlateSurface, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${d.label} (${d.volumeMl}ml · ${"%.1f".format(d.abvPercent)}%)", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text("${timeFmt.format(Date(d.timestampMs))} · ${"%.1f".format(d.ethanolGrams)}g · ${d.stomach.displayName}", color = Color(0xFFA0A8B3), fontSize = 12.sp)
                        }
                        TextButton(onClick = { scope.launch { MobileSessionRepository.shiftDrinkTimestamp(context, d.id, -15) } }) {
                            Text("-15m", color = AmberAccent)
                        }
                        IconButton(onClick = { scope.launch { MobileSessionRepository.deleteDrink(context, d.id) } }) {
                            Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFA0A8B3))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DualCurveCanvas(curve: List<CurvePoint>, drinks: List<DrinkTap>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(SlateCard, RoundedCornerShape(12.dp))) {
        if (curve.size < 2) return@Canvas
        val pad = 16.dp.toPx()
        val w = size.width - pad * 2
        val h = size.height - pad * 2
        val maxBac = (curve.maxOfOrNull { it.calcPromille } ?: 0.5).coerceAtLeast(0.5)
        val minT = curve.first().timestampMs.toDouble()
        val spanT = (curve.last().timestampMs - curve.first().timestampMs).coerceAtLeast(1L).toDouble()

        val calcPath = Path()
        val watchPath = Path()
        var watchStarted = false

        curve.forEachIndexed { idx, pt ->
            val x = pad + ((pt.timestampMs - minT) / spanT).toFloat() * w
            val yCalc = pad + h - (pt.calcPromille / maxBac).toFloat().coerceIn(0f, 1f) * h
            if (idx == 0) calcPath.moveTo(x, yCalc) else calcPath.lineTo(x, yCalc)

            pt.watchHrDelta?.let { hr ->
                val norm = ((hr + 2.0) / 22.0).toFloat().coerceIn(0f, 1f)
                val yW = pad + h - norm * h
                if (!watchStarted) {
                    watchPath.moveTo(x, yW); watchStarted = true
                } else watchPath.lineTo(x, yW)
            }
        }

        drawPath(calcPath, color = AmberAccent, style = Stroke(width = 3.dp.toPx()))
        if (watchStarted) drawPath(watchPath, color = TealAccent, style = Stroke(width = 2.5.dp.toPx()))

        // Drink markers along x-axis
        drinks.forEach { d ->
            val ratio = ((d.timestampMs - minT) / spanT).toFloat()
            if (ratio in 0f..1f) {
                drawCircle(AmberAccent, radius = 4.dp.toPx(), center = Offset(pad + ratio * w, size.height - 8.dp.toPx()))
            }
        }
    }
}

@Composable
private fun CalibrationHistoryTab(recoveries: List<OvernightRecoveryEntity>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bacInput by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf("rising") }
    var confounder by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Fuel-Cell Breathalyzer Calibration", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Pair watch sessions with fuel-cell readings and hard-negative tags (caffeine, post_workout, sick) to train your personal model.", color = Color(0xFFA0A8B3), fontSize = 13.sp)
        }
        item {
            OutlinedTextField(
                value = bacInput,
                onValueChange = { bacInput = it.filter { c -> c.isDigit() || c == '.' } },
                label = { Text("Breathalyzer Reading (‰, e.g. 0.45)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("sober", "rising", "peak", "falling").forEach { p ->
                    FilterChip(selected = phase == p, onClick = { phase = p }, label = { Text(p) })
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = confounder,
                onValueChange = { confounder = it },
                label = { Text("Optional Confounder Tag (post_workout, caffeine, sick)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val v = bacInput.toDoubleOrNull() ?: return@Button
                        scope.launch {
                            MobileSessionRepository.logCalibration(context, v, phase, confounder)
                            bacInput = ""
                            statusMsg = "Saved calibration log (${"%.2f".format(v)}‰)."
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Log Reading") }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val file = MobileSessionRepository.exportDatasetJson(context)
                            statusMsg = "Exported JSON -> ${file.name}"
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Export JSON") }
            }
            statusMsg?.let { Text(it, color = TealAccent, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        item {
            HorizontalDivider(color = SlateCard)
            Spacer(Modifier.height(6.dp))
            Text("Overnight Recovery (Health Connect)", style = MaterialTheme.typography.titleMedium)
        }
        items(recoveries) { rec ->
            Surface(shape = RoundedCornerShape(14.dp), color = SlateSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("${rec.sleepDateIso} · Peak ${"%.2f".format(rec.peakCalcPromille)}‰", fontWeight = FontWeight.Bold)
                    Text(
                        "Sleep ${rec.sleepMinutes / 60}h ${rec.sleepMinutes % 60}m · RHR ${rec.sleepRhrBpm?.toInt() ?: "--"} bpm · Min SpO2 ${rec.spo2MinPct?.toInt() ?: "--"}%",
                        color = Color(0xFFA0A8B3),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetsEditorTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var presets by remember { mutableStateOf(MobileSessionRepository.getPresets(context)) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Watch & Widget Drink Shortcuts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Changes sync automatically to your Pixel Watch 3 Tile and home screen widgets.", color = Color(0xFFA0A8B3), fontSize = 13.sp)

        presets.forEachIndexed { idx, p ->
            Surface(shape = RoundedCornerShape(16.dp), color = SlateSurface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("+${p.label} (${"%.1f".format(p.ethanolGrams)} g ethanol)", fontWeight = FontWeight.Bold, color = AmberAccent)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = p.volumeMl.toString(),
                            onValueChange = { v ->
                                val ml = v.toIntOrNull() ?: p.volumeMl
                                presets = presets.toMutableList().also { it[idx] = p.copy(volumeMl = ml) }
                            },
                            label = { Text("ml") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = p.abvPercent.toString(),
                            onValueChange = { v ->
                                val abv = v.toDoubleOrNull() ?: p.abvPercent
                                presets = presets.toMutableList().also { it[idx] = p.copy(abvPercent = abv) }
                            },
                            label = { Text("ABV %") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                scope.launch {
                    MobileSessionRepository.savePresets(context, presets)
                    savedMsg = "Synced presets to Pixel Watch 3 & widgets."
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) { Text("Save & Sync Shortcuts", fontWeight = FontWeight.Bold) }

        savedMsg?.let { Text(it, color = TealAccent, fontSize = 12.sp) }
    }
}

@Composable
private fun SettingsProfileTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val init = remember { MobileSessionRepository.getProfile(context) }

    var weightStr by remember { mutableStateOf(init.weightKg.toString()) }
    var rStr by remember { mutableStateOf(init.rFactor.toString()) }
    var betaStr by remember { mutableStateOf(init.betaPromillePerHr.toString()) }
    var hrSensStr by remember { mutableStateOf(init.hrBpmPerPromille.toString()) }
    var stomach by remember { mutableStateOf(init.defaultStomach) }
    var backendUrl by remember { mutableStateOf(init.backendUrl) }
    var msg by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Personal Metabolism Setup", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = weightStr,
                    onValueChange = { weightStr = it },
                    label = { Text("Weight (kg)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = {
                    scope.launch {
                        val kg = HealthConnectRecoveryWorker.readLatestWeightKg(context)
                        if (kg != null) {
                            weightStr = String.format(Locale.US, "%.1f", kg)
                            msg = "Loaded weight from Health Connect."
                        } else {
                            msg = "No weight record found in Health Connect."
                        }
                    }
                }) { Text("Sync HC") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = rStr,
                    onValueChange = { rStr = it },
                    label = { Text("Widmark r (0.68 M / 0.55 F)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = betaStr,
                    onValueChange = { betaStr = it },
                    label = { Text("Elimination (‰/hr)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        item {
            OutlinedTextField(
                value = hrSensStr,
                onValueChange = { hrSensStr = it },
                label = { Text("Watch HR Sensitivity (bpm per 1.0‰)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Text("Default Stomach State", color = Color(0xFFA0A8B3), fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StomachState.entries.forEach { st ->
                    FilterChip(selected = stomach == st, onClick = { stomach = st }, label = { Text(st.displayName) })
                }
            }
        }
        item {
            OutlinedTextField(
                value = backendUrl,
                onValueChange = { backendUrl = it },
                label = { Text("Optional Self-Hosted Python Backend URL") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Button(
                onClick = {
                    val updated = UserProfile(
                        weightKg = weightStr.toDoubleOrNull() ?: init.weightKg,
                        rFactor = rStr.toDoubleOrNull() ?: init.rFactor,
                        betaPromillePerHr = betaStr.toDoubleOrNull() ?: init.betaPromillePerHr,
                        hrBpmPerPromille = hrSensStr.toDoubleOrNull() ?: init.hrBpmPerPromille,
                        defaultStomach = stomach,
                        backendUrl = backendUrl.trim()
                    )
                    scope.launch {
                        MobileSessionRepository.saveProfile(context, updated)
                        msg = "Profile saved & synced to Pixel Watch 3."
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text("Save Profile & Sync to Watch", fontWeight = FontWeight.Bold) }
            msg?.let { Text(it, color = TealAccent, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}
