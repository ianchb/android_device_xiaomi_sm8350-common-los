/*
 * Copyright (C) 2020-2024 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;

import androidx.preference.ListPreference;
import androidx.preference.PreferenceScreen;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ThermalSettingsActivity extends CollapsingToolbarBaseActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.thermal_title);
        if (state == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame,
                            new ProfilesFragment()).commit();
        }
    }

    public static final class ProfilesFragment extends SettingsBasePreferenceFragment {
        private final ExecutorService mLoader = Executors.newSingleThreadExecutor();

        @Override
        public void onCreatePreferences(Bundle state, String rootKey) {
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
            ThermalSettingsActivity activity = (ThermalSettingsActivity) requireActivity();
            PackageManager pm = activity.getPackageManager();
            mLoader.execute(() -> {
                Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                Map<String, String> labels = new HashMap<>();
                for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    labels.put(info.activityInfo.packageName,
                            info.activityInfo.applicationInfo.loadLabel(pm).toString());
                }
                ArrayList<String> packages = new ArrayList<>(labels.keySet());
                Collator collator = Collator.getInstance();
                packages.sort((a, b) -> collator.compare(labels.get(a), labels.get(b)));
                activity.runOnUiThread(() -> {
                    if (!isAdded() || activity.isDestroyed()) return;
                    for (String pkg : packages) addApp(pkg, labels.get(pkg));
                });
            });
        }

        private void addApp(String pkg, String label) {
            PreferenceScreen screen = getPreferenceScreen();
            ThermalProfiles app = (ThermalProfiles) requireActivity().getApplication();
            SharedPreferences profiles = app.getSharedPreferences(ThermalProfiles.PREFS, Context.MODE_PRIVATE);
            ListPreference pref = new ListPreference(screen.getContext());
            pref.setKey(pkg);
            pref.setPersistent(false);
            pref.setIconSpaceReserved(false);
            pref.setTitle(label);
            pref.setDialogTitle(label);
            pref.setEntries(R.array.thermal_names);
            pref.setEntryValues(ThermalProfiles.VALUES);
            pref.setValue(profiles.getString(pkg, ThermalProfiles.DEFAULT));
            pref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            pref.setOnPreferenceChangeListener((p, value) -> {
                if (ThermalProfiles.DEFAULT.equals(value)) {
                    profiles.edit().remove(pkg).apply();
                } else {
                    profiles.edit().putString(pkg, (String) value).apply();
                }
                app.refresh();
                return true;
            });
            screen.addPreference(pref);
        }

        @Override
        public void onDestroy() {
            mLoader.shutdownNow();
            super.onDestroy();
        }
    }
}
