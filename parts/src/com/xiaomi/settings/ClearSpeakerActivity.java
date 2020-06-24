/*
 * Copyright (C) 2020-2023 Paranoid Android
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.FooterPreference;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

import java.util.List;

public final class ClearSpeakerActivity extends CollapsingToolbarBaseActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.clear_speaker_title);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if (state == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame,
                            new SpeakerFragment()).commit();
        }
    }

    public static final class SpeakerFragment extends SettingsBasePreferenceFragment {
        private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Runnable mTimeout = this::stop;
        private AudioManager mAudio;
        private AudioFocusRequest mFocus;
        private MediaPlayer mPlayer;
        private Preference mButton;

        @Override
        public void onCreatePreferences(Bundle state, String rootKey) {
            mAudio = requireContext().getSystemService(AudioManager.class);
            PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(requireContext());
            setPreferenceScreen(screen);
            mButton = new Preference(screen.getContext());
            mButton.setIcon(R.drawable.ic_clear_speaker);
            mButton.setTitle(R.string.speaker_play);
            mButton.setSummary(R.string.clear_speaker_summary);
            mButton.setOnPreferenceClickListener(pref -> {
                if (mPlayer == null) {
                    play();
                } else {
                    stop();
                }
                return true;
            });
            screen.addPreference(mButton);
            FooterPreference footer = new FooterPreference(screen.getContext());
            footer.setTitle(R.string.speaker_info);
            screen.addPreference(footer);
        }

        private void play() {
            List<AudioDeviceInfo> outputs = mAudio.getAudioDevicesForAttributes(MEDIA);
            if (outputs.size() != 1 || outputs.get(0).getType() != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    || mAudio.getMode() != AudioManager.MODE_NORMAL
                    || mAudio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                Toast.makeText(requireContext(), R.string.speaker_unavailable, Toast.LENGTH_LONG).show();
                return;
            }
            mFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(MEDIA)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0) stop();
                    }, mHandler).build();
            try {
                if (mAudio.requestAudioFocus(mFocus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    fail();
                    return;
                }
                mPlayer = MediaPlayer.create(requireContext(), R.raw.clear_speaker_sound, MEDIA, 0);
                if (mPlayer == null || !mPlayer.setPreferredDevice(outputs.get(0))) {
                    fail();
                    return;
                }
                mPlayer.setOnErrorListener((player, what, extra) -> {
                    if (player == mPlayer) fail();
                    return true;
                });
                mPlayer.addOnRoutingChangedListener(router -> {
                    if (router != mPlayer) return;
                    List<AudioDeviceInfo> devices = router.getRoutedDevices();
                    if (devices.size() != 1 || devices.get(0).getType()
                            != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) stop();
                }, mHandler);
                mPlayer.setLooping(true);
                mPlayer.start();
                mButton.setTitle(R.string.speaker_stop);
                mHandler.postDelayed(mTimeout, 30_000);
            } catch (IllegalStateException | IllegalArgumentException | SecurityException e) {
                fail();
            }
        }

        private void fail() {
            stop();
            Toast.makeText(requireContext(), R.string.speaker_failed, Toast.LENGTH_SHORT).show();
        }

        private void stop() {
            mHandler.removeCallbacks(mTimeout);
            if (mPlayer != null) {
                mPlayer.release();
                mPlayer = null;
                mButton.setTitle(R.string.speaker_play);
            }
            if (mFocus != null) {
                mAudio.abandonAudioFocusRequest(mFocus);
                mFocus = null;
            }
        }

        @Override
        public void onPause() {
            stop();
            super.onPause();
        }
    }
}
