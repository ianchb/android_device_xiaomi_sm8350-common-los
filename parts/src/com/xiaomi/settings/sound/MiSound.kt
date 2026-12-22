/*
 * Copyright (C) 2018 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.sound

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.util.Log
import java.util.UUID

internal class MiSound(private val context: Context, private val prefs: SharedPreferences) :
    AudioEffect(EFFECT_TYPE_NULL, UUID_MI_SOUND, 0, 0) {

    private val audio = context.getSystemService(AudioManager::class.java)!!
    private val listener =
        AudioManager.OnDevicesForAttributesChangedListener { _, _ ->
            if (active)
                runCatching { route() }.onFailure { Log.e("MiSound", "Route change failed", it) }
        }
    private var active = false

    fun start() {
        set(25, 1)
        checkStatus(setEnabled(true))
        set(4, 1)
        set(15, 4)
        configure(PRESET, gains(prefs))
        set(20, 0)
        configure(HEARING, prefs.getString(HEARING, "")!!)
        audio.addOnDevicesForAttributesChangedListener(MEDIA, context.mainExecutor, listener)
        active = true
        route()
    }

    private var testing: String? = null

    fun setTest(kind: String?) {
        val previous = testing
        testing = kind
        when {
            kind != null -> configure(kind, "")
            previous == HEARING -> configure(HEARING, prefs.getString(HEARING, "")!!)
            previous == SOUND_ID -> route()
        }
    }

    private fun route() {
        val name = headset(context)
        set(
            1,
            when (name) {
                "em006" -> 18
                "em033" -> 25
                null -> 0
                else -> 5
            },
        )
        if (testing == SOUND_ID) return
        val selected = name?.let { prefs.getString(selection(it), "") }.orEmpty()
        configure(SOUND_ID, prefs.getString(selected, "")!!)
    }

    private fun set(id: Int, value: Int) = checkStatus(setParameter(id, value))

    private fun band(id: Int, index: Int, value: String) {
        val gain = value.toFloat()
        require(gain.isFinite())
        checkStatus(setParameter(intArrayOf(id, index), gain.toString().toByteArray()))
    }

    fun configure(key: String, value: String) {
        when (key) {
            PRESET ->
                value
                    .split(',')
                    .also { require(it.size == 10) }
                    .forEachIndexed { i, gain -> band(2, i, gain) }
            SOUND_ID -> {
                if (value.isEmpty()) {
                    set(24, 0)
                    return
                }
                // The effect commits the six SoundID gains only on receipt of index 8.
                val gains = value.split(',')
                require(gains.size == 6)
                set(24, 1)
                repeat(9) { band(23, it, gains.getOrElse(it) { "0" }) }
            }
            HEARING -> {
                set(9, if (value.isEmpty()) 0 else 1)
                if (value.isEmpty()) return
                val example = value.toIntOrNull() ?: 0
                set(14, example)
                if (example != 0) return
                // The sixth band commits the five staged values for each ear.
                value
                    .split(',')
                    .also { require(it.size == 12) }
                    .forEachIndexed { i, gain ->
                        val index = i % 6 + 1
                        band((if (index == 6) 10 else 12) + i / 6, index, gain)
                    }
            }
            else -> error("Unknown MiSound preference")
        }
    }

    fun stop() {
        try {
            if (active) {
                active = false
                audio.removeOnDevicesForAttributesChangedListener(listener)
            }
            set(4, 0)
            set(25, 0)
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
        val MEDIA =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        const val PRESET = "misound_preset"
        const val FLAT = "0,0,0,0,0,0,0,0,0,0"
        const val CUSTOM = "misound_custom_gains"

        fun gains(prefs: SharedPreferences, key: String = PRESET): String {
            val bands = prefs.getString(key, FLAT)!!.split(',')
            if (bands.size !in listOf(7, 10)) return FLAT
            return List(10) {
                    bands.getOrNull(it)?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(-6f, 6f)
                        ?: 0f
                }
                .joinToString(",") { it.toString().removeSuffix(".0") }
        }

        const val HEARING = "misound_hearing"
        const val SOUND_ID = "misound_soundid"
        const val ASSETS = "/system_ext/etc/misound/"

        fun selection(name: String) = "sound_id_current#$name"

        fun headset(context: Context): String? {
            val audio = context.getSystemService(AudioManager::class.java)!!
            val route = audio.getDevicesForAttributes(MEDIA).firstOrNull() ?: return null
            return when (route.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET -> {
                    if (
                        route.type != AudioDeviceInfo.TYPE_USB_HEADSET &&
                            BluetoothAdapter.checkBluetoothAddress(route.address)
                    ) {
                        val adapter =
                            context.getSystemService(BluetoothManager::class.java)?.adapter
                        val name =
                            runCatching { adapter?.getRemoteDevice(route.address)?.name }
                                .getOrNull()
                        if (!name.isNullOrBlank()) return name
                    }
                    val device =
                        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
                            it.type == route.type && it.address == route.address
                        }
                    val label =
                        device?.productName?.toString()?.takeIf { it.isNotBlank() } ?: route.name
                    label.removePrefix("USB-Audio -").trim().takeIf { it.isNotBlank() }
                }
                else -> null
            }
        }

        fun available() = AudioEffect.queryEffects()?.any { it.uuid == UUID_MI_SOUND } == true
    }
}
