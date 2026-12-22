/*
 * Copyright (C) 2023-24 Paranoid Android
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.sound.preference

import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Spatializer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.Preference.OnPreferenceChangeListener
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import com.xiaomi.settings.R
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_BASS
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_DIALOGUE
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_HP_VIRTUALIZER
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_IEQ
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_PRESET
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_PROFILE
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_RESET
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_SPK_VIRTUALIZER
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_STEREO
import com.xiaomi.settings.sound.DolbyConstants.Companion.PREF_VOLUME
import com.xiaomi.settings.sound.DolbyConstants.Companion.dlog
import com.xiaomi.settings.sound.DolbyController
import com.xiaomi.settings.sound.MiSound
import com.xiaomi.settings.sound.MiSoundActivity

class DolbySettingsFragment : SettingsBasePreferenceFragment(), OnPreferenceChangeListener {

    private val modePref by lazy { findPreference<ListPreference>(DolbyController.MODE)!! }
    private val profilePref by lazy { findPreference<ListPreference>(PREF_PROFILE)!! }
    private val presetPref by lazy { findPreference<Preference>(PREF_PRESET)!! }
    private val ieqPref by lazy { findPreference<DolbyIeqPreference>(PREF_IEQ)!! }
    private val dialoguePref by lazy { findPreference<ListPreference>(PREF_DIALOGUE)!! }
    private val bassPref by lazy { findPreference<SwitchPreferenceCompat>(PREF_BASS)!! }
    private val hpVirtPref by lazy { findPreference<SwitchPreferenceCompat>(PREF_HP_VIRTUALIZER)!! }
    private val spkVirtPref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_SPK_VIRTUALIZER)!!
    }
    private val volumePref by lazy { findPreference<SwitchPreferenceCompat>(PREF_VOLUME)!! }
    private val resetPref by lazy { findPreference<Preference>(PREF_RESET)!! }
    private val settingsCategory by lazy {
        findPreference<PreferenceCategory>("dolby_category_settings")!!
    }
    private var stereoPref: ListPreference? = null

    private val dolbyController by lazy { DolbyController.getInstance(requireContext()) }
    private val audioManager by lazy {
        requireContext().getSystemService(AudioManager::class.java)!!
    }
    private val handler = Handler(Looper.getMainLooper())

    private var isOnSpeaker = true
        set(value) {
            if (field == value) return
            field = value
            dlog(TAG, "setIsOnSpeaker($value)")
            updateProfileSpecificPrefs()
        }

    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
                dlog(TAG, "onAudioDevicesAdded")
                updateSpeakerState()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
                dlog(TAG, "onAudioDevicesRemoved")
                updateSpeakerState()
            }
        }

    private val routeListener =
        AudioManager.OnDevicesForAttributesChangedListener { _, _ ->
            if (isResumed) updateProfileSpecificPrefs()
        }

    private val spatial by lazy { audioManager.spatializer }
    private val spatialListener =
        object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(spat: Spatializer, enabled: Boolean) =
                refresh()

            override fun onSpatializerAvailableChanged(spat: Spatializer, available: Boolean) =
                refresh()

            private fun refresh() {
                if (isResumed && dolbyController.mode == DolbyController.XIAOMI) updateMiSound()
            }
        }

    private fun updateMiSound() {
        val name = MiSound.headset(requireContext())
        val prefs =
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(requireContext())
        findPreference<Preference>("misound_custom")!!.apply {
            isEnabled = name != null
            summary = MiSoundActivity.headsetLabel(requireContext(), name)
        }
        val presets = resources.getStringArray(R.array.dirac_preset_pref_values)
        val index =
            if (prefs.getBoolean("mi_eq_manual", false)) 0
            else presets.indexOf(MiSound.gains(prefs)).coerceAtLeast(0)
        findPreference<Preference>("misound_eq")!!.summary =
            resources.getStringArray(R.array.dirac_preset_pref_entries)[index]

        val route = audioManager.getDevicesForAttributes(MiSound.MEDIA).firstOrNull()
        findPreference<SwitchPreferenceCompat>("misound_spatial")!!.apply {
            isEnabled =
                route != null &&
                    spatial.immersiveAudioLevel > 0 &&
                    spatial.isAvailableForDevice(route) &&
                    spatial.isAvailable
            setSummary(
                when {
                    !isEnabled -> R.string.mi_unavailable
                    name == null -> R.string.mi_spatial_audio_summary_spk
                    else -> R.string.mi_spatial_audio_summary
                }
            )
            isChecked = isEnabled && spatial.isEnabled
            setOnPreferenceChangeListener { _, value ->
                if (
                    route == null ||
                        route != audioManager.getDevicesForAttributes(MiSound.MEDIA).firstOrNull()
                )
                    return@setOnPreferenceChangeListener false
                runCatching {
                        if (value as Boolean) {
                            spatial.addCompatibleAudioDevice(route)
                            spatial.setEnabled(true)
                        } else spatial.removeCompatibleAudioDevice(route)
                    }
                    .onFailure {
                        Toast.makeText(requireContext(), R.string.effect_failed, Toast.LENGTH_SHORT)
                            .show()
                    }
                handler.post { if (isResumed) updateMiSound() }
                false
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        dlog(TAG, "onCreatePreferences")
        setPreferencesFromResource(R.xml.dolby_settings, rootKey)

        stereoPref = findPreference<ListPreference>(PREF_STEREO)!!
        if (!resources.getBoolean(R.bool.dolby_stereo_widening_supported)) {
            settingsCategory.removePreference(stereoPref!!)
            stereoPref = null
        }

        preferenceManager.preferenceDataStore =
            DolbyPreferenceStore(requireContext()).also { it.profile = 0 }

        val modes = linkedMapOf(DolbyController.DOLBY to R.string.dolby_title)
        if (dolbyController.supportsMiSound) modes[DolbyController.XIAOMI] = R.string.effect_xiaomi
        modes[DolbyController.ORIGINAL] = R.string.effect_original
        modePref.entries = modes.values.map { getString(it) }.toTypedArray()
        modePref.entryValues = modes.keys.toTypedArray()
        modePref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        modePref.onPreferenceChangeListener = this
        for (key in listOf("misound_custom", "misound_eq")) {
            findPreference<Preference>(key)!!.setOnPreferenceClickListener {
                MiSoundActivity.open(requireContext(), key)
                true
            }
        }

        profilePref.onPreferenceChangeListener = this
        hpVirtPref.onPreferenceChangeListener = this
        spkVirtPref.onPreferenceChangeListener = this
        stereoPref?.onPreferenceChangeListener = this
        dialoguePref.onPreferenceChangeListener = this
        bassPref.onPreferenceChangeListener = this
        volumePref.onPreferenceChangeListener = this
        ieqPref.onPreferenceChangeListener = this

        resetPref.setOnPreferenceClickListener {
            dolbyController.resetProfileSpecificSettings()
            updateProfileSpecificPrefs()
            Toast.makeText(
                    requireContext(),
                    getString(R.string.dolby_reset_profile_toast, profilePref.summary),
                    Toast.LENGTH_SHORT,
                )
                .show()
            true
        }

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
        updateSpeakerState()
        updateProfileSpecificPrefs()
    }

    override fun onDestroyView() {
        dlog(TAG, "onDestroyView")
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        spatial.addOnSpatializerStateChangedListener(
            requireContext().mainExecutor,
            spatialListener,
        )
        audioManager.addOnDevicesForAttributesChangedListener(
            MiSound.MEDIA,
            requireContext().mainExecutor,
            routeListener,
        )
        updateProfileSpecificPrefs()
    }

    override fun onPause() {
        spatial.removeOnSpatializerStateChangedListener(spatialListener)
        audioManager.removeOnDevicesForAttributesChangedListener(routeListener)
        super.onPause()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any): Boolean {
        dlog(TAG, "onPreferenceChange: key=${preference.key} value=$newValue")
        when (preference.key) {
            DolbyController.MODE -> {
                val success = dolbyController.selectMode(newValue as String)
                updateProfileSpecificPrefs()
                return success
            }
            PREF_PROFILE -> {
                val profile = newValue.toString().toInt()
                dolbyController.profile = profile
                updateProfileSpecificPrefs()
            }

            PREF_SPK_VIRTUALIZER -> {
                dolbyController.setSpeakerVirtEnabled(newValue as Boolean)
            }

            PREF_HP_VIRTUALIZER -> {
                dolbyController.setHeadphoneVirtEnabled(newValue as Boolean)
            }

            PREF_STEREO -> {
                dolbyController.setStereoWideningAmount(newValue.toString().toInt())
            }

            PREF_DIALOGUE -> {
                dolbyController.setDialogueEnhancerAmount(newValue.toString().toInt())
            }

            PREF_BASS -> {
                dolbyController.setBassEnhancerEnabled(newValue as Boolean)
            }

            PREF_VOLUME -> {
                dolbyController.setVolumeLevelerEnabled(newValue as Boolean)
            }

            PREF_IEQ -> {
                dolbyController.setIeqPreset(newValue.toString().toInt())
            }

            else -> return false
        }
        return true
    }

    private fun updateSpeakerState() {
        val device = audioManager.getDevicesForAttributes(ATTRIBUTES_MEDIA).firstOrNull()
        isOnSpeaker = (device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    private fun updateProfileSpecificPrefs() {
        val unknownRes = getString(R.string.dolby_unknown)
        val headphoneRes = getString(R.string.dolby_connect_headphones)
        val mode = dolbyController.mode
        modePref.value = mode
        val dsOn = mode == DolbyController.DOLBY
        findPreference<PreferenceCategory>("misound_settings")!!.isVisible =
            mode == DolbyController.XIAOMI
        if (mode == DolbyController.XIAOMI) updateMiSound()
        profilePref.isVisible = dsOn
        settingsCategory.isVisible = dsOn
        if (!dsOn) return
        val currentProfile = dolbyController.profile
        val store = preferenceManager.preferenceDataStore as DolbyPreferenceStore
        if (store.profile != currentProfile) store.profile = currentProfile

        dlog(
            TAG,
            "updateProfileSpecificPrefs: dsOn=$dsOn currentProfile=$currentProfile" +
                " isOnSpeaker=$isOnSpeaker",
        )

        profilePref.apply {
            if (entryValues.contains(currentProfile.toString())) {
                summary = "%s"
                value = currentProfile.toString()
            } else {
                summary = unknownRes
                dlog(TAG, "current profile $currentProfile unknown")
            }
        }

        val enable = currentProfile != -1
        presetPref.setEnabled(enable)
        spkVirtPref.setEnabled(enable)
        ieqPref.setEnabled(enable)
        dialoguePref.setEnabled(enable)
        volumePref.setEnabled(enable)
        resetPref.setEnabled(enable)
        hpVirtPref.setEnabled(enable && !isOnSpeaker)
        stereoPref?.setEnabled(enable && !isOnSpeaker)
        bassPref.setEnabled(enable)

        if (!enable) return

        presetPref.summary = dolbyController.getPresetName()

        val ieqValue = dolbyController.getIeqPreset(currentProfile)
        ieqPref.apply {
            if (entryValues.contains(ieqValue.toString())) {
                summary = "%s"
                value = ieqValue.toString()
            } else {
                summary = unknownRes
                dlog(TAG, "ieq value $ieqValue unknown")
            }
        }

        val deValue = dolbyController.getDialogueEnhancerAmount(currentProfile).toString()
        dialoguePref.apply {
            if (entryValues.contains(deValue)) {
                summary = "%s"
                value = deValue
            } else {
                summary = unknownRes
                dlog(TAG, "dialogue enhancer value $deValue unknown")
            }
        }

        spkVirtPref.setChecked(dolbyController.getSpeakerVirtEnabled(currentProfile))
        volumePref.setChecked(dolbyController.getVolumeLevelerEnabled(currentProfile))
        bassPref.setChecked(dolbyController.getBassEnhancerEnabled(currentProfile))

        // below prefs are not enabled on loudspeaker
        if (isOnSpeaker) {
            stereoPref?.summary = headphoneRes
            hpVirtPref.summary = headphoneRes
            return
        }

        val swValue = dolbyController.getStereoWideningAmount(currentProfile).toString()
        stereoPref?.apply {
            if (entryValues.contains(swValue)) {
                summary = "%s"
                value = swValue
            } else {
                summary = unknownRes
                dlog(TAG, "stereo widening value $swValue unknown")
            }
        }

        hpVirtPref.apply {
            setChecked(dolbyController.getHeadphoneVirtEnabled(currentProfile))
            summary = null
        }
    }

    companion object {
        private const val TAG = "DolbySettingsFragment"
        private val ATTRIBUTES_MEDIA =
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    }
}
