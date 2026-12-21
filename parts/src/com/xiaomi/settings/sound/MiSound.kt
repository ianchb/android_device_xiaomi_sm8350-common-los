/*
 * Copyright (C) 2018 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.sound

import android.content.SharedPreferences
import android.media.audiofx.AudioEffect
import java.util.UUID

internal class MiSound : AudioEffect(EFFECT_TYPE_NULL, UUID_MI_SOUND, 0, 0) {
    fun start(prefs: SharedPreferences) {
        checkStatus(setEnabled(true))
        checkStatus(setParameter(MUSIC, 1))
        configure(SCENE, prefs.getString(SCENE, "4")!!)
        configure(HEADSET, prefs.getString(HEADSET, "0")!!)
        configure(PRESET, prefs.getString(PRESET, "0,0,0,0,0,0,0")!!)
    }

    fun configure(key: String, value: String) {
        when (key) {
            SCENE -> checkStatus(setParameter(15, value.toInt()))
            HEADSET -> checkStatus(setParameter(1, value.toInt()))
            PRESET -> value.split(',').forEachIndexed { band, gain ->
                checkStatus(setParameter(intArrayOf(2, band), gain.toFloat().toString().toByteArray()))
            }
            else -> error("Unknown MiSound preference")
        }
    }

    fun stop() {
        try {
            checkStatus(setParameter(MUSIC, 0))
        } finally {
            try {
                checkStatus(setEnabled(false))
            } finally {
                release()
            }
        }
    }

    companion object {
        private val UUID_MI_SOUND = UUID.fromString("5b8e36a5-144a-4c38-b1d7-0002a5d5c51b")
        private const val MUSIC = 4
        const val SCENE = "misound_scene"
        const val HEADSET = "misound_headset"
        const val PRESET = "misound_preset"

        fun available() = AudioEffect.queryEffects()?.any { it.uuid == UUID_MI_SOUND } == true
    }
}
