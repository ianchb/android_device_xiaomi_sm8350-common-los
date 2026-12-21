/*
 * Copyright (C) 2023-24 Paranoid Android
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.sound

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.xiaomi.settings.R

class DolbyTileService : TileService() {

    private val dolbyController by lazy { DolbyController.getInstance(applicationContext) }

    override fun onStartListening() {
        super.onStartListening()
        update()
    }

    override fun onClick() {
        super.onClick()
        val next = when (dolbyController.mode) {
            DolbyController.DOLBY -> if (dolbyController.supportsMiSound) DolbyController.XIAOMI
                                    else DolbyController.ORIGINAL
            DolbyController.XIAOMI -> DolbyController.ORIGINAL
            else -> DolbyController.DOLBY
        }
        dolbyController.selectMode(next)
        update()
    }

    private fun update() {
        qsTile?.apply {
            val mode = dolbyController.mode
            state = if (mode == DolbyController.ORIGINAL) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            subtitle = getString(when (mode) {
                DolbyController.DOLBY -> R.string.dolby_title
                DolbyController.XIAOMI -> R.string.effect_xiaomi
                else -> R.string.effect_original
            })
            updateTile()
        }
    }
}
