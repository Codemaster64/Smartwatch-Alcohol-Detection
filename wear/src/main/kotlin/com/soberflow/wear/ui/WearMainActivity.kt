package com.soberflow.wear.ui

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.*
import com.soberflow.wear.data.WearSessionStore

class WearMainActivity : ComponentActivity() {

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permLauncher.launch(
            arrayOf(
                Manifest.permission.BODY_SENSORS,
                Manifest.permission.ACTIVITY_RECOGNITION,
                Manifest.permission.POST_NOTIFICATIONS
            )
        )

        setContent {
            var tick by remember { mutableIntStateOf(0) }
            val snap = remember(tick) { WearSessionStore.currentSnapshot(this) }

            MaterialTheme {
                ScreenScaffold {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = snap.formattedPromille(),
                            style = MaterialTheme.typography.displaySmall,
                            color = Color(0xFFF5A623)
                        )
                        Text(
                            text = "Watch ${snap.formattedHrDelta()} · ${snap.formattedSoberCountdown()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF149A9B)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactButton(onClick = {
                                WearSessionStore.logPresetDrink(this@WearMainActivity, "BEER")
                                tick++
                            }) { Text("+Beer") }
                            CompactButton(onClick = {
                                startActivity(Intent(this@WearMainActivity, CustomDrinkActivity::class.java))
                            }) { Text("+Custom") }
                        }
                        Spacer(Modifier.height(6.dp))
                        CompactButton(onClick = {
                            WearSessionStore.startOrToggleSession(this@WearMainActivity)
                            tick++
                        }) {
                            Text(
                                when {
                                    !snap.isActiveSession -> "Start Session"
                                    snap.isDrinkingActive -> "Done Drinking"
                                    else -> "End Session"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
