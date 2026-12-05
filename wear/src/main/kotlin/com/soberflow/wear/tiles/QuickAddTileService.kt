package com.soberflow.wear.tiles

import android.content.ComponentName
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.ModifiersBuilders.clickable
import androidx.wear.protolayout.material3.*
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import com.soberflow.wear.data.WearSessionStore
import com.soberflow.wear.ui.CustomDrinkActivity

/**
 * Pixel Watch 3 Tile 2: 2x2 Quick-Add Grid (+Beer, +Wine, +Shot, +Custom)
 * with instant background logging for presets, launchAction for CustomDrinkActivity,
 * and a dynamic Undo EdgeButton.
 */
class QuickAddTileService : Material3TileService() {

    override suspend fun MaterialScope.tileResponse(
        requestParams: RequestBuilders.TileRequest
    ): TileBuilders.Tile {
        when (requestParams.currentState.lastClickableId) {
            "add_beer" -> WearSessionStore.logPresetDrink(context, "BEER")
            "add_wine" -> WearSessionStore.logPresetDrink(context, "WINE")
            "add_shot" -> WearSessionStore.logPresetDrink(context, "SHOT")
            "undo_last" -> WearSessionStore.undoLastDrink(context)
        }

        val session = WearSessionStore.getSession(context)
        val presets = WearSessionStore.getPresets(context).associateBy { it.id }
        val customTarget = ComponentName(context.packageName, CustomDrinkActivity::class.java.name)

        return tile(
            timeline = timeline(
                timelineEntry(
                    primaryLayout(
                        titleSlot = { text("+ Quick Add".layoutString) },
                        mainSlot = {
                            Column.Builder()
                                .addContent(
                                    buttonGroup {
                                        buttonGroupItem {
                                            textButton(
                                                onClick = clickable(id = "add_beer", action = loadAction()),
                                                labelContent = { text("+${presets["BEER"]?.label ?: "Beer"}".layoutString) }
                                            )
                                        }
                                        buttonGroupItem {
                                            textButton(
                                                onClick = clickable(id = "add_wine", action = loadAction()),
                                                labelContent = { text("+${presets["WINE"]?.label ?: "Wine"}".layoutString) }
                                            )
                                        }
                                    }
                                )
                                .addContent(
                                    buttonGroup {
                                        buttonGroupItem {
                                            textButton(
                                                onClick = clickable(id = "add_shot", action = loadAction()),
                                                labelContent = { text("+${presets["SHOT"]?.label ?: "Shot"}".layoutString) }
                                            )
                                        }
                                        buttonGroupItem {
                                            textButton(
                                                onClick = clickable(id = "open_custom", action = launchAction(customTarget)),
                                                labelContent = { text("+Custom".layoutString) }
                                            )
                                        }
                                    }
                                )
                                .build()
                        },
                        bottomSlot = {
                            val showUndo = session.canShowUndo()
                            textEdgeButton(
                                onClick = clickable(
                                    id = if (showUndo) "undo_last" else "open_custom_bottom",
                                    action = if (showUndo) loadAction() else launchAction(customTarget)
                                ),
                                labelContent = {
                                    text((if (showUndo) "Undo (${session.lastDrinkLabel})" else "Custom").layoutString)
                                }
                            )
                        }
                    )
                )
            )
        )
    }
}
