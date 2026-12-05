package com.soberflow.wear.tiles

import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.ModifiersBuilders.clickable
import androidx.wear.protolayout.material3.*
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.tooling.preview.TilePreviewData
import com.soberflow.wear.data.WearSessionStore

/**
 * Pixel Watch 3 Tile 1: Dual Monitor (Calc Promille + Sober Countdown + Watch HR Delta)
 * with curved bottom EdgeButton toggling Start Session / Done Drinking / End.
 */
class BacMonitorTileService : Material3TileService() {

    override suspend fun MaterialScope.tileResponse(
        requestParams: RequestBuilders.TileRequest
    ): TileBuilders.Tile {
        if (requestParams.currentState.lastClickableId == "toggle_session") {
            WearSessionStore.startOrToggleSession(context)
        }

        val snap = WearSessionStore.currentSnapshot(context)
        val amber = argb(0xFFF5A623.toInt())
        val teal = argb(0xFF149A9B.toInt())

        val edgeLabel = when {
            !snap.isActiveSession -> "Start Session"
            snap.isDrinkingActive -> "Done Drinking"
            else -> "End Session"
        }

        return tile(
            timeline = timeline(
                timelineEntry(
                    primaryLayout(
                        titleSlot = {
                            text(
                                text = "Calc ${snap.formattedPromille()}".layoutString,
                                typography = Typography.TITLE_MEDIUM,
                                color = amber.toLayoutColor()
                            )
                        },
                        mainSlot = {
                            text(
                                text = "Sober ${snap.formattedSoberCountdown()}
Watch ${snap.formattedHrDelta()}".layoutString,
                                typography = Typography.BODY_LARGE,
                                maxLines = 2,
                                color = teal.toLayoutColor()
                            )
                        },
                        bottomSlot = {
                            textEdgeButton(
                                onClick = clickable(id = "toggle_session", action = loadAction()),
                                labelContent = { text(edgeLabel.layoutString) }
                            )
                        }
                    )
                )
            )
        )
    }
}
