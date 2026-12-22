// SPDX-License-Identifier: Apache-2.0

package com.miui.misound.soundid.controller;

import androidx.annotation.Keep;

/** Class and method names form the JNI ABI of shennong's SoundID processor. */
@Keep
public final class AudioTrackController {
    static {
        System.loadLibrary("native-lib");
    }

    public native int soundID_init(int channels, float rate);
    public native int soundID_reset();
    public native int soundID_set_state(int state);
    public native int setGain_ab_Init();
    public native int soundID_set_state_op(int option);
    public native int soundID_earphone_one_frame_process_ab(short[] in, short[] out,
            int channels, int frames, int option);
    public native int soundID_set_Gain(int step, int choice);
    public native int soundID_set_Gain_back(int step);
    public native float soundID_get_Gain(float[] a, float[] left, float[] b, float[] right);
    public native float soundID_get_Coeff(float[] frequencies, float[] coefficients);
}
