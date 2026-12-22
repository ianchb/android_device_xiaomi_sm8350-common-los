// SPDX-License-Identifier: Apache-2.0
package com.xiaomi.settings.sound

import android.content.Intent
import android.media.*
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.settingslib.spa.widget.ui.CategoryTitle
import com.xiaomi.settings.R
import java.util.concurrent.Executors

class ListeningTestActivity : ComponentActivity() {
    private val audio by lazy { getSystemService(AudioManager::class.java)!! }
    private val headset by lazy { intent.getStringExtra("headset") }
    private val hearing
        get() = intent.action == MiSound.HEARING

    private data class Song(
        val title: Int,
        val description: Int,
        val seconds: Int,
        val file: String,
    )

    // Shennong indexes the tracks by position. The first two asset names are reversed.
    private val songs =
        listOf(
            Song(
                R.string.mi_sound_id_music_one_title,
                R.string.mi_sound_id_music_one_description,
                16,
                "NightFever220311.aac",
            ),
            Song(
                R.string.mi_sound_id_music_two_title,
                R.string.mi_sound_id_music_two_description,
                29,
                "RainyCity220311.aac",
            ),
            Song(
                R.string.mi_sound_id_music_three_title,
                R.string.mi_sound_id_music_three_description,
                45,
                "Trace220311.aac",
            ),
        )
    private var song by mutableStateOf<Song?>(null)
    private var started by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var prompt by mutableIntStateOf(R.string.mi_can_you_here)
    private var answer by mutableStateOf<((Boolean) -> Unit)?>(null)
    private var playing by mutableIntStateOf(-1)
    private var heard by mutableIntStateOf(0)
    private var selection by mutableIntStateOf(-1)
    private var confirm by mutableStateOf(false)
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    private var previousVolume: Int? = null
    private var player: MediaPlayer? = null
    private var session: SoundIdSession? = null
    private var step by mutableIntStateOf(0)
    private val order = (0..11).shuffled()
    private val thresholds = IntArray(12)
    private val frequencies = listOf(250, 500, 1000, 2000, 4000, 8000)
    private val levels =
        floatArrayOf(
            .0005f,
            .0007f,
            .001f,
            .0014f,
            .002f,
            .0028f,
            .004f,
            .0056f,
            .0079f,
            .0112f,
            .0158f,
            .0224f,
            .0316f,
            .0447f,
            .0631f,
            .0891f,
            .1258f,
        )
    private val routeListener =
        AudioManager.OnDevicesForAttributesChangedListener { _, _ ->
            if (MiSound.headset(this) != headset) finish()
        }
    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(MiSound.MEDIA)
            .setOnAudioFocusChangeListener { if (it < 0) finish() }
            .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SoundTransition(started, isRoot = { !it }) { active -> TestPage(active) } }
    }

    @Composable
    private fun TestPage(active: Boolean) {
        val title =
            when {
                !hearing -> R.string.mi_sound_id_function_name
                active -> R.string.mi_sound_test_title
                else -> R.string.mi_music_add_my_sound
            }
        SoundPage(
            stringResource(title),
            bottom = {
                when {
                    !active ->
                        Button(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            enabled = hearing || song != null,
                            onClick = { startTest() },
                        ) {
                            Text(stringResource(R.string.mi_sound_id_begin_test))
                        }
                    hearing ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            listOf(false, true).forEach { yes ->
                                Button(
                                    enabled = answer != null,
                                    onClick = { answer?.invoke(yes) },
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                                    colors =
                                        if (yes) ButtonDefaults.buttonColors()
                                        else ButtonDefaults.filledTonalButtonColors(),
                                ) {
                                    Text(
                                        stringResource(
                                            if (yes) R.string.mi_heard_yes else R.string.mi_heard_no
                                        )
                                    )
                                }
                            }
                        }
                    else ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (step > 0)
                                OutlinedButton(
                                    onClick = { submit(true) },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                                ) {
                                    Text(stringResource(R.string.mi_sound_id_test_pre_question))
                                }
                            Button(
                                onClick = {
                                    if (step == 5) {
                                        stop()
                                        confirm = true
                                    } else submit(false)
                                },
                                enabled = !busy && selection >= 0,
                                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            ) {
                                Text(
                                    stringResource(
                                        if (step == 5) R.string.mi_sound_id_test_finish
                                        else R.string.mi_sound_id_test_next_question
                                    )
                                )
                            }
                        }
                }
            },
        ) {
            when {
                !active && hearing -> {
                    listOf(
                            R.string.mi_first_note,
                            R.string.mi_second_note,
                            R.string.mi_third_note,
                            R.string.mi_four_note,
                        )
                        .forEachIndexed { i, res ->
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(Modifier.fillMaxWidth().padding(20.dp)) {
                                    Text(
                                        (i + 1).toString(),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(stringResource(res, 3), Modifier.padding(start = 16.dp))
                                }
                            }
                        }
                }
                !active -> Songs()
                hearing -> {
                    Text(
                        "${step*100/12}%",
                        Modifier.align(Alignment.CenterHorizontally),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    val progress = animateFloatAsState(step / 12f)
                    LinearProgressIndicator(
                        progress = { progress.value },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    )
                    val points =
                        FloatArray(12) {
                            if (thresholds[it] == 0) -42f else thresholds[it].toFloat()
                        }
                    Curve(points)
                    Text(
                        stringResource(prompt),
                        Modifier.align(Alignment.CenterHorizontally).padding(20.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                else -> Compare()
            }
        }
    }

    @Composable
    private fun Songs() {
        Text(stringResource(R.string.mi_sound_id_select_music_note), Modifier.padding(10.dp))
        CategoryTitle(stringResource(R.string.mi_sound_id_select_music))
        val c = MaterialTheme.colorScheme
        songs.forEachIndexed { i, s ->
            val border by
                animateColorAsState(if (song == s) c.primary else c.primary.copy(alpha = 0f))
            Surface(
                onClick = { song = s },
                modifier =
                    Modifier.padding(bottom = 8.dp).fillMaxWidth().semantics {
                        selected = song == s
                    },
                shape = RoundedCornerShape(24.dp),
                color = listOf(c.primaryContainer, c.tertiaryContainer, c.secondaryContainer)[i],
                border = androidx.compose.foundation.BorderStroke(2.dp, border),
            ) {
                Row(Modifier.heightIn(min = 108.dp).padding(20.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(s.title), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(s.description, s.seconds))
                    }
                    SelectionMark(song == s)
                }
            }
        }
    }

    @Composable
    private fun Compare() {
        val labels =
            listOf(
                R.string.mi_sound_id_selection_default_keyboard_a,
                R.string.mi_sound_id_selection_keyboard_b,
                R.string.mi_sound_id_selection_no_difference,
                R.string.mi_sound_id_selection_neither,
            )
        Crossfade(step, label = "SoundID round") { round ->
            Text(
                "${round+1}/6",
                Modifier.fillMaxWidth().padding(8.dp),
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        Text(stringResource(R.string.mi_sound_id_test_select_note), Modifier.padding(8.dp))
        Row(
            Modifier.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(2) { i ->
                val c = MaterialTheme.colorScheme
                val background by
                    animateColorAsState(if (playing == i) c.primary else c.primaryContainer)
                val foreground by
                    animateColorAsState(if (playing == i) c.onPrimary else c.onPrimaryContainer)
                Surface(
                    onClick = { listen(i) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(26.dp),
                    color = background,
                    contentColor = foreground,
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            stringResource(labels[i]),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Icon(
                            if (playing == i) Icons.Default.Clear else Icons.Default.PlayArrow,
                            null,
                            Modifier.align(Alignment.End).size(36.dp),
                        )
                    }
                }
            }
        }
        labels.forEachIndexed { i, label ->
            val radius by animateDpAsState(if (selection == i) 28.dp else 16.dp)
            val colors = MaterialTheme.colorScheme
            val background by
                animateColorAsState(
                    if (selection == i) colors.primary else colors.secondaryContainer
                )
            val foreground by
                animateColorAsState(
                    if (selection == i) colors.onPrimary else colors.onSecondaryContainer
                )
            Button(
                onClick = { selection = i },
                enabled = !busy && heard == 3,
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = 54.dp).semantics {
                        selected = selection == i
                    },
                shape = RoundedCornerShape(radius),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = background,
                        contentColor = foreground,
                    ),
            ) {
                Text(stringResource(label))
            }
        }
        if (confirm)
            AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.mi_sound_id_test_finish_title)) },
                text = { Text(stringResource(R.string.mi_sound_id_test_finish_note)) },
                dismissButton = {
                    TextButton(onClick = { confirm = false }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            confirm = false
                            submit(false)
                        }
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            )
    }

    private fun startTest() {
        if (started || MiSound.headset(this) != headset) return
        started = true
        if (!hearing) {
            attempt { session = SoundIdSession(MiSound.ASSETS + checkNotNull(song).file) }
            return
        }
        val stream = AudioManager.STREAM_MUSIC
        val index =
            (0..audio.getStreamMaxVolume(stream)).minBy {
                kotlin.math.abs(
                    audio.getStreamVolumeDb(stream, it, AudioDeviceInfo.TYPE_WIRED_HEADSET) + 27f
                )
            }
        previousVolume = audio.getStreamVolume(stream)
        audio.setStreamVolume(stream, index, 0)
        tone()
    }

    override fun onResume() {
        super.onResume()
        audio.addOnDevicesForAttributesChangedListener(
            MiSound.MEDIA,
            this.mainExecutor,
            routeListener,
        )
        if (
            headset == null ||
                MiSound.headset(this) != headset ||
                audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        ) {
            finish()
        }
    }

    private fun stop() {
        generation++
        player?.release()
        player = null
        playing = -1
    }

    private fun restoreVolume() {
        previousVolume?.let {
            if (MiSound.headset(this) == headset)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
        }
        previousVolume = null
    }

    override fun onPause() {
        stop()
        restoreVolume()
        audio.abandonAudioFocusRequest(focus)
        audio.removeOnDevicesForAttributesChangedListener(routeListener)
        if (!isFinishing) finish()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun attempt(block: () -> Unit) {
        runCatching(block).onFailure {
            Log.e("MiSound", "Listening test failed", it)
            runOnUiThread {
                if (!isFinishing) {
                    Toast.makeText(this, R.string.effect_failed, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    private fun complete(value: String, curve: FloatArray? = null) {
        stop()
        setResult(
            RESULT_OK,
            Intent().putExtra("value", value).putExtra("curve", curve).putExtra("song", song?.file),
        )
        finish()
    }

    private fun listen(index: Int) {
        val pause = playing == index
        stop()
        if (pause) return
        val current = generation
        playing = index
        worker.execute {
            attempt {
                if (current != generation) return@attempt
                checkNotNull(session).play(index, { current == generation }) {
                    runOnUiThread { if (current == generation) heard = heard or (1 shl index) }
                }
                runOnUiThread { if (current == generation) playing = -1 }
            }
        }
    }

    private fun submit(back: Boolean) {
        if (busy) return
        busy = true
        stop()
        val current = generation
        worker.execute {
            attempt {
                val dsp = checkNotNull(session)
                if (back) dsp.previous() else dsp.choose(selection)
                val result = if (!back && step == 5) dsp.result() else null
                val curve = result?.let { dsp.curve() }
                runOnUiThread {
                    if (current != generation || isFinishing) return@runOnUiThread
                    if (result != null) complete(result.joinToString(","), curve)
                    else {
                        step += if (back) -1 else 1
                        selection = -1
                        heard = 0
                        busy = false
                    }
                }
            }
        }
    }

    // Xiaomi starts at -42 dB and brackets the threshold in 6 dB then 3 dB steps.
    private fun tone(level: Int = 0, ascending: Boolean? = null, previous: Int? = null) {
        stop()
        answer = null
        val ear = order[step]
        val hz = frequencies[ear % 6]
        prompt = if (ascending == null) R.string.mi_can_you_here else R.string.mi_now_here
        fun respond(heard: Boolean) {
            answer = null
            val up = ascending ?: !heard
            val next = level + if (heard) (if (up) -1 else -2) else (if (up) 2 else 1)
            if (previous == null && next in -7..7) {
                tone(next, up, if (heard == up) (if (heard) level else level + 2) else null)
                return
            }
            thresholds[ear] =
                -42 +
                    3 *
                        when {
                            previous == null -> next.coerceIn(-8, 8)
                            heard -> level
                            else -> previous
                        }
            if (++step < 12) tone() else complete(thresholds.joinToString(","))
        }
        attempt {
            val volume = levels[level + 8]
            val tone = MediaPlayer()
            player = tone
            tone.setAudioAttributes(MiSound.MEDIA)
            tone.setDataSource(MiSound.ASSETS + hz + "hz.wav")
            tone.isLooping = true
            tone.setVolume(if (ear < 6) volume else 0f, if (ear < 6) 0f else volume)
            tone.setOnPreparedListener {
                if (player == it) {
                    it.start()
                    answer = ::respond
                }
            }
            tone.setOnErrorListener { _, _, _ ->
                finish()
                true
            }
            tone.prepareAsync()
        }
    }
}
