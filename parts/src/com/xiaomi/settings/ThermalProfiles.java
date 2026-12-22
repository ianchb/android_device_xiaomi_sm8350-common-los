/*
 * Copyright (C) 2020 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings;

import android.app.ActivityManager;
import android.app.ActivityTaskManager;
import android.app.Application;
import android.app.KeyguardManager;
import android.app.TaskStackListener;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.UserHandle;
import android.util.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;

public final class ThermalProfiles extends Application {
    static final String PREFS = "thermal_profiles";
    static final String DEFAULT = "0";
    static final String[] VALUES = {DEFAULT, "12", "8", "9", "14"};

    private static final Set<String> VALID_PROFILES = Set.of(VALUES);
    private static final Path NODE = Path.of("/sys/class/thermal/thermal_message/sconfig");
    private static final String TAG = "XiaomiThermal";
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mUpdate = this::update;
    private SharedPreferences mProfiles;
    private boolean mSupported;
    private boolean mListening;
    private String mApplied;

    @Override
    public void onCreate() {
        super.onCreate();
        if (!getPackageName().equals(getProcessName())) return;
        if (!UserHandle.SYSTEM.equals(android.os.Process.myUserHandle())
                || !"renoir".equals(Build.DEVICE)) return;

        mProfiles = getSharedPreferences(PREFS, MODE_PRIVATE);
        IntentFilter filter = new IntentFilter(Intent.ACTION_BOOT_COMPLETED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        registerReceiver(mReceiver, filter, RECEIVER_NOT_EXPORTED);
        IntentFilter removed = new IntentFilter(Intent.ACTION_PACKAGE_FULLY_REMOVED);
        removed.addDataScheme("package");
        registerReceiver(mReceiver, removed, RECEIVER_NOT_EXPORTED);
        if (Files.isWritable(NODE)) initialize();
    }

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
                initialize();
                return;
            }
            if (Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(intent.getAction())) {
                mProfiles.edit().remove(intent.getData().getSchemeSpecificPart()).apply();
            }
            refresh();
        }
    };

    private void initialize() {
        mSupported = Files.isWritable(NODE);
        ComponentName page = new ComponentName(this, ThermalSettingsActivity.class);
        int state = mSupported ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        if (getPackageManager().getComponentEnabledSetting(page) != state) {
            getPackageManager().setComponentEnabledSetting(page, state, PackageManager.DONT_KILL_APP);
        }
        refresh();
    }

    void refresh() {
        if (!mSupported) return;
        boolean listen = !mProfiles.getAll().isEmpty()
                && ActivityManager.getCurrentUser() == UserHandle.USER_SYSTEM
                && getSystemService(PowerManager.class).isInteractive();
        if (listen != mListening) {
            try {
                if (listen) {
                    ActivityTaskManager.getService().registerTaskStackListener(mTasks);
                } else {
                    ActivityTaskManager.getService().unregisterTaskStackListener(mTasks);
                }
                mListening = listen;
            } catch (RemoteException | SecurityException e) {
                Log.e(TAG, "Cannot track the foreground task", e);
            }
        }
        update();
    }

    private final TaskStackListener mTasks = new TaskStackListener() {
        @Override
        public void onTaskStackChanged() {
            mHandler.removeCallbacks(mUpdate);
            mHandler.post(mUpdate);
        }
    };

    private void update() {
        String value = DEFAULT;
        if (mListening && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            try {
                ActivityTaskManager.RootTaskInfo task =
                        ActivityTaskManager.getService().getFocusedRootTaskInfo();
                if (task != null && task.userId == UserHandle.USER_SYSTEM && task.topActivity != null) {
                    value = mProfiles.getString(task.topActivity.getPackageName(), DEFAULT);
                }
            } catch (RemoteException | SecurityException e) {
                Log.w(TAG, "Cannot get focused task", e);
            }
        }
        if (!VALID_PROFILES.contains(value)) value = DEFAULT;
        if (value.equals(mApplied)) return;
        if (mApplied == null && DEFAULT.equals(value) && mProfiles.getAll().isEmpty()) return;
        try {
            // mi_thermald loads thermal-normal.conf on 0. Its initial -1 leaves the last profile active.
            Files.writeString(NODE, value, StandardOpenOption.WRITE);
            mApplied = value;
        } catch (IOException e) {
            Log.e(TAG, "Cannot apply thermal profile " + value, e);
        }
    }
}
