// SPDX-License-Identifier: Apache-2.0

package com.xiaomi.settings.sound

import android.media.*
import com.miui.misound.soundid.controller.AudioTrackController
import java.nio.ByteOrder

/** All decoder and SoundID operations run on the same worker, including choices. */
internal class SoundIdSession(private val path: String) {
    private val dsp = AudioTrackController()
    private var rate = 0
    private var round = 0

    fun choose(option: Int) {
        check(round < 6 && option in 0..3)
        dsp.soundID_set_Gain(round++, option)
    }

    fun previous() {
        check(round > 0)
        dsp.soundID_set_Gain_back(--round)
    }

    fun result(): FloatArray {
        check(round == 6)
        val first = FloatArray(3)
        val second = FloatArray(3)
        dsp.soundID_get_Gain(FloatArray(3), first, FloatArray(3), second)
        return first + second
    }

    fun curve(): FloatArray {
        check(round == 6)
        return FloatArray(8).also { dsp.soundID_get_Coeff(FloatArray(8), it) }
    }

    fun play(option: Int, running: () -> Boolean, started: () -> Unit) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            val index =
                (0 until extractor.trackCount).first {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) ==
                        MediaFormat.MIMETYPE_AUDIO_AAC
                }
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 2)
            if (rate == 0) {
                rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                dsp.soundID_init(2, rate.toFloat())
                dsp.soundID_set_state(1)
                dsp.setGain_ab_Init()
            }
            dsp.soundID_reset()
            dsp.soundID_set_state_op(option)
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val track =
                    AudioTrack.Builder()
                        .setAudioAttributes(MiSound.MEDIA)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(rate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                .build()
                        )
                        .build()
                try {
                    track.play()
                    decode(extractor, codec, track, option, running, started)
                } finally {
                    track.release()
                }
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun decode(
        source: MediaExtractor,
        codec: MediaCodec,
        track: AudioTrack,
        option: Int,
        running: () -> Boolean,
        started: () -> Unit,
    ) {
        val info = MediaCodec.BufferInfo()
        var done = false
        var notified = false
        val input = ShortArray(2048)
        val output = ShortArray(2048)
        while (running()) {
            val slot = if (done) -1 else codec.dequeueInputBuffer(5000)
            if (slot >= 0) {
                val size = source.readSampleData(codec.getInputBuffer(slot)!!, 0)
                done = size < 0
                codec.queueInputBuffer(
                    slot,
                    0,
                    size.coerceAtLeast(0),
                    source.sampleTime.coerceAtLeast(0),
                    if (done) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                )
                if (!done) source.advance()
            }
            val id = codec.dequeueOutputBuffer(info, 5000)
            if (id < 0) continue
            if (info.size > 0) {
                val samples =
                    codec.getOutputBuffer(id)!!.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (samples.hasRemaining() && running()) {
                    val size = minOf(input.size, samples.remaining())
                    check(size % 2 == 0)
                    samples.get(input, 0, size)
                    dsp.soundID_earphone_one_frame_process_ab(input, output, 2, size / 2, option)
                    check(track.write(output, 0, size) == size)
                    if (!notified) {
                        notified = true
                        started()
                    }
                }
            }
            codec.releaseOutputBuffer(id, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }
}
