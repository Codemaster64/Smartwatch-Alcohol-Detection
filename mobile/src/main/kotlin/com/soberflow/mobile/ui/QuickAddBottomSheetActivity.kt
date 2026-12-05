package com.soberflow.mobile.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.shared.calc.BacCalculator
import com.soberflow.shared.model.StomachState
import kotlinx.coroutines.launch

/**
 * Fast modal bottom sheet launched by Quick Settings Tile 2 ("Add Alcohol")
 * or home-screen widget "+Custom" buttons. Works over the lock screen.
 */
class QuickAddBottomSheetActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val presets = MobileSessionRepository.getPresets(this)
        val session = MobileSessionRepository.getSession(this)
        val profile = MobileSessionRepository.getProfile(this)

        setContent {
            SoberFlowTheme {
                val scope = rememberCoroutineScope()
                var volumeStr by remember { mutableStateOf(session.lastCustomVolumeMl.toString()) }
                var abvStr by remember { mutableStateOf(String.format("%.1f", session.lastCustomAbvPercent)) }
                var stomach by remember { mutableStateOf(profile.defaultStomach) }
                var backdateMin by remember { mutableIntStateOf(0) }

                val vol = volumeStr.toIntOrNull() ?: 0
                val abv = abvStr.toDoubleOrNull() ?: 0.0
                val grams = BacCalculator.ethanolGrams(vol, abv)

                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x99000000)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        color = SlateSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Quick Add Drink", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                TextButton(onClick = { finish() }) { Text("Close") }
                            }

                            // 1-tap presets
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                presets.forEach { p ->
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                MobileSessionRepository.logPresetDrink(this@QuickAddBottomSheetActivity, p.id, backdateMin)
                                                finish()
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = SlateCard, contentColor = Color.White)
                                    ) {
                                        Text("+${p.label}")
                                    }
                                }
                            }

                            HorizontalDivider(color = SlateCard)

                            // Custom ml + ABV %
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = volumeStr,
                                    onValueChange = { volumeStr = it.filter { c -> c.isDigit() } },
                                    label = { Text("Amount (ml)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = abvStr,
                                    onValueChange = { abvStr = it.filter { c -> c.isDigit() || c == '.' } },
                                    label = { Text("Strength (%)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            // Stomach state + backdate pills
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StomachState.entries.forEach { st ->
                                    FilterChip(
                                        selected = stomach == st,
                                        onClick = { stomach = st },
                                        label = { Text(st.displayName) }
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                FilterChip(
                                    selected = backdateMin > 0,
                                    onClick = { backdateMin = when (backdateMin) { 0 -> 15; 15 -> 30; else -> 0 } },
                                    label = { Text(if (backdateMin == 0) "Now" else "-${backdateMin}m") }
                                )
                            }

                            Button(
                                onClick = {
                                    if (vol > 0 && abv > 0.0) {
                                        scope.launch {
                                            MobileSessionRepository.logDrink(
                                                context = this@QuickAddBottomSheetActivity,
                                                label = "${vol}ml ${"%.1f".format(abv)}%",
                                                volumeMl = vol,
                                                abvPercent = abv,
                                                stomach = stomach,
                                                timestampMs = System.currentTimeMillis() - backdateMin * 60_000L
                                            )
                                            finish()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color.Black)
                            ) {
                                Text("Add Custom · ${"%.1f".format(grams)} g ethanol", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
