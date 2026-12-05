package com.soberflow.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.*
import com.soberflow.shared.calc.BacCalculator
import com.soberflow.wear.data.WearSessionStore

/**
 * Custom Drink Entry on Pixel Watch 3:
 * - Default: Dual rotary crown PickerGroup (ml + ABV %)
 * - Toggle: Compact 123 Numpad for exact odd amounts/strengths
 * - Top pill: "Same again" one-tap repeat of last custom drink
 * - Optional "-15m" backdate toggle
 */
class CustomDrinkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = WearSessionStore.getSession(this)
        val profile = WearSessionStore.getProfile(this)

        setContent {
            MaterialTheme {
                CustomDrinkWatchScreen(
                    lastCustomMl = session.lastCustomVolumeMl,
                    lastCustomAbv = session.lastCustomAbvPercent,
                    onLogDrink = { ml, abv, backdateMin ->
                        val ts = System.currentTimeMillis() - backdateMin * 60_000L
                        WearSessionStore.logDrink(
                            context = this,
                            label = "${ml}ml ${"%.1f".format(abv)}%",
                            volumeMl = ml,
                            abvPercent = abv,
                            stomach = profile.defaultStomach,
                            timestampMs = ts,
                            presetId = null
                        )
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun CustomDrinkWatchScreen(
    lastCustomMl: Int,
    lastCustomAbv: Double,
    onLogDrink: (ml: Int, abv: Double, backdateMin: Int) -> Unit
) {
    val volumes = remember { (10..1000 step 10).toList() }
    val abvs = remember { (1..120).map { it * 0.5 } }

    val initVolIdx = remember { volumes.indexOfFirst { it >= lastCustomMl }.coerceAtLeast(0) }
    val initAbvIdx = remember { abvs.indexOfFirst { it >= lastCustomAbv }.coerceAtLeast(0) }

    val volState = rememberPickerState(initialNumberOfOptions = volumes.size, initiallySelectedOption = initVolIdx)
    val abvState = rememberPickerState(initialNumberOfOptions = abvs.size, initiallySelectedOption = initAbvIdx)

    var selectedCol by remember { mutableIntStateOf(0) }
    var useNumpad by remember { mutableStateOf(false) }
    var backdate15m by remember { mutableStateOf(false) }

    var numpadField by remember { mutableIntStateOf(0) } // 0 = ml, 1 = %
    var mlText by remember { mutableStateOf(lastCustomMl.toString()) }
    var abvText by remember { mutableStateOf(String.format("%.1f", lastCustomAbv)) }

    val currentMl = if (useNumpad) (mlText.toIntOrNull() ?: 330).coerceIn(5, 2000) else volumes[volState.selectedOptionIndex]
    val currentAbv = if (useNumpad) (abvText.toDoubleOrNull() ?: 4.5).coerceIn(0.5, 96.0) else abvs[abvState.selectedOptionIndex]
    val grams = BacCalculator.ethanolGrams(currentMl, currentAbv)

    ScreenScaffold(
        edgeButton = {
            EdgeButton(
                onClick = { onLogDrink(currentMl, currentAbv, if (backdate15m) 15 else 0) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF149A9B))
            ) {
                Text("Add · ${"%.1f".format(grams)} g")
            }
        }
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactButton(onClick = { onLogDrink(lastCustomMl, lastCustomAbv, 0) }) {
                    Text("Same", maxLines = 1)
                }
                CompactButton(onClick = { useNumpad = !useNumpad }) {
                    Text(if (useNumpad) "Wheel" else "123", maxLines = 1)
                }
                CompactButton(onClick = { backdate15m = !backdate15m }) {
                    Text(if (backdate15m) "-15m" else "Now", maxLines = 1)
                }
            }

            if (!useNumpad) {
                PickerGroup(
                    selectedPickerState = if (selectedCol == 0) volState else abvState,
                    autoCenter = false,
                    modifier = Modifier.weight(1f)
                ) {
                    PickerGroupItem(
                        pickerState = volState,
                        selected = selectedCol == 0,
                        onSelected = { selectedCol = 0 },
                        option = { idx, _ -> Text("${volumes[idx]} ml") }
                    )
                    PickerGroupItem(
                        pickerState = abvState,
                        selected = selectedCol == 1,
                        onSelected = { selectedCol = 1 },
                        option = { idx, _ -> Text("${"%.1f".format(abvs[idx])}%") }
                    )
                }
            } else {
                CompactWatchNumpad(
                    mlText = mlText,
                    abvText = abvText,
                    activeField = numpadField,
                    onSelectField = { numpadField = it },
                    onKey = { key ->
                        val cur = if (numpadField == 0) mlText else abvText
                        val next = when (key) {
                            "⌫" -> cur.dropLast(1)
                            "." -> if (numpadField == 1 && !cur.contains(".")) "$cur." else cur
                            else -> if (cur.length < 5) cur + key else cur
                        }
                        if (numpadField == 0) mlText = next else abvText = next
                    }
                )
            }
        }
    }
}

@Composable
private fun CompactWatchNumpad(
    mlText: String,
    abvText: String,
    activeField: Int,
    onSelectField: (Int) -> Unit,
    onKey: (String) -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactButton(onClick = { onSelectField(0) }) {
                Text("${mlText.ifEmpty { "0" }}ml" + if (activeField == 0) "*" else "")
            }
            CompactButton(onClick = { onSelectField(1) }) {
                Text("${abvText.ifEmpty { "0" }}%" + if (activeField == 1) "*" else "")
            }
        }
        val rows = listOf(listOf("1", "2", "3", "4", "5"), listOf("6", "7", "8", "9", "0", ".", "⌫"))
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { k ->
                    CompactButton(onClick = { onKey(k) }) { Text(k) }
                }
            }
        }
    }
}
