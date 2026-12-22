// SPDX-License-Identifier: Apache-2.0
package com.xiaomi.settings.sound

import android.app.AlertDialog as PlatformDialog
import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.rememberNavController
import androidx.preference.PreferenceManager
import com.android.settingslib.spa.framework.compose.localNavController
import com.android.settingslib.spa.framework.theme.SettingsTheme
import com.android.settingslib.spa.widget.preference.SwitchPreference
import com.android.settingslib.spa.widget.preference.SwitchPreferenceModel
import com.android.settingslib.spa.widget.scaffold.SettingsScaffold
import com.android.settingslib.spa.widget.ui.CategoryTitle
import com.xiaomi.settings.R
import kotlin.math.roundToInt

// Match SettingsLib SPA's internal AnimatedNavGraphBuilder for in-activity pages.
@Composable
internal fun <T> SoundTransition(
    page: T,
    isRoot: (T) -> Boolean,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val direction = if (isRoot(targetState)) SlideDirection.End else SlideDirection.Start
            val enter =
                slideIntoContainer(direction, tween(300, 75, LinearOutSlowInEasing)) { it / 5 } +
                    fadeIn(tween(300, 75, LinearOutSlowInEasing))
            val exit =
                slideOutOfContainer(direction, tween(300)) { it / 5 } +
                    fadeOut(tween(75, easing = FastOutLinearInEasing))
            enter togetherWith exit
        },
        label = "MiSound page",
    ) {
        content(it)
    }
}

@Composable
internal fun SelectionMark(visible: Boolean) {
    AnimatedVisibility(visible, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        Icon(Icons.Default.Check, null, Modifier.padding(end = 8.dp))
    }
}

@Composable
internal fun SoundPage(
    title: String,
    bottom: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsTheme {
        CompositionLocalProvider(rememberNavController().localNavController()) {
            SettingsScaffold(title = title) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                    Column(
                        Modifier.fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        content = content,
                    )
                    bottom()
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

class MiSoundActivity : ComponentActivity() {
    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(this) }
    private val controller by lazy { DolbyController.getInstance(this) }
    private val audio by lazy { getSystemService(AudioManager::class.java)!! }
    private val page
        get() = intent.action!!

    private val hearing
        get() = page == MiSound.HEARING

    private var name by mutableStateOf<String?>(null)
    private var revision by mutableIntStateOf(0)
    private var details by mutableStateOf<String?>(null)
    private var generated by mutableStateOf<String?>(null)
    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(MiSound.MEDIA)
            .setOnAudioFocusChangeListener { if (it < 0) stopPreview() }
            .build()
    private var preview: MediaPlayer? = null
    private var duration by mutableIntStateOf(0)
    private var previewId by mutableStateOf<String?>(null)
    private var previewMode: Boolean? = null
    private var playing by mutableStateOf(false)
    private var position by mutableFloatStateOf(0f)
    private var seeking by mutableStateOf(false)
    private val listener =
        AudioManager.OnDevicesForAttributesChangedListener { _, _ ->
            if (name != MiSound.headset(this)) {
                stopPreview()
                details = null
                name = MiSound.headset(this)
            }
        }
    private val test =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            controller.setListeningTest(null)
            val data = result.data ?: return@registerForActivityResult
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val value = data.getStringExtra("value") ?: return@registerForActivityResult
            val gains = value.split(',')
            if (
                gains.size != (if (hearing) 12 else 6) ||
                    gains.any { it.toFloatOrNull()?.isFinite() != true }
            ) {
                android.widget.Toast.makeText(
                        this,
                        R.string.effect_failed,
                        android.widget.Toast.LENGTH_SHORT,
                    )
                    .show()
                return@registerForActivityResult
            }
            val names = profileIds().map(::profileName).toSet()
            var number = prefs.getInt(page + "_count", 0) + 1
            while (hearing && defaultProfileName(number) in names) number++
            val id = "$page#$number"
            val editor = prefs.edit().putInt(page + "_count", number).putString(id, value)
            if (!hearing) {
                var displayNumber = 1
                while (defaultProfileName(displayNumber) in names) displayNumber++
                editor.putInt("$id.number", displayNumber)
            }
            data.getFloatArrayExtra("curve")?.let {
                editor.putString("$id.curve", it.joinToString(","))
            }
            data.getStringExtra("song")?.let { editor.putString("$id.song", it) }
            editor.apply()
            generated = id
            revision++
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        generated = savedInstanceState?.getString("generated")
        details = savedInstanceState?.getString("details")
        setContent {
            SoundTransition((generated ?: details).orEmpty(), isRoot = { it.isEmpty() }) { result ->
                if (result.isNotEmpty()) Result(result) else MainPage()
            }
        }
    }

    @Composable
    private fun MainPage() {
        val title =
            stringResource(
                when (page) {
                    "misound_eq" -> R.string.mi_equalizer
                    MiSound.HEARING -> R.string.mi_music_customized_sound_title
                    MiSound.SOUND_ID -> R.string.mi_sound_id_function_name
                    else -> R.string.mi_sound_id_pref_name
                }
            )
        SoundPage(
            title,
            bottom = {
                if ((hearing || page == MiSound.SOUND_ID) && name != null) {
                    Button(
                        onClick = {
                            if (controller.setListeningTest(page))
                                test.launch(
                                    Intent(this, ListeningTestActivity::class.java)
                                        .setAction(page)
                                        .putExtra("headset", name)
                                )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Icon(Icons.Default.Add, null)
                        Text(
                            stringResource(
                                if (hearing) R.string.mi_music_add_my_sound
                                else R.string.mi_sound_id_add_effect
                            )
                        )
                    }
                }
            },
        ) {
            when (page) {
                "misound_eq" -> Equalizer()
                MiSound.HEARING,
                MiSound.SOUND_ID -> Profiles()
                else -> Custom()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("generated", generated)
        outState.putString("details", details)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (controller.mode != DolbyController.XIAOMI) {
            finish()
            return
        }
        name = MiSound.headset(this)
        audio.addOnDevicesForAttributesChangedListener(MiSound.MEDIA, mainExecutor, listener)
    }

    override fun onPause() {
        audio.removeOnDevicesForAttributesChangedListener(listener)
        stopPreview()
        super.onPause()
    }

    @Composable
    private fun Tile(
        title: String,
        summary: String? = null,
        first: Boolean = true,
        last: Boolean = true,
        checked: Boolean? = null,
        enabled: Boolean = true,
        detail: (() -> Unit)? = null,
        action: () -> Unit,
    ) {
        val r by animateDpAsState(if (checked == true) 24.dp else 5.dp)
        val colors = MaterialTheme.colorScheme
        val background by
            animateColorAsState(
                if (checked == true) colors.primaryContainer else colors.surfaceContainerLow
            )
        val foreground by
            animateColorAsState(
                if (checked == true) colors.onPrimaryContainer else colors.onSurface
            )
        val opacity by animateFloatAsState(if (enabled) 1f else .5f)
        val a = if (first) 24.dp else r
        val b = if (last) 24.dp else r
        Surface(
            shape = RoundedCornerShape(a, a, b, b),
            color = background,
            contentColor = foreground,
            modifier = Modifier.alpha(opacity),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 72.dp)
                    .clickable(enabled = enabled, onClick = action)
                    .semantics { if (checked != null) selected = checked }
                    .padding(start = 18.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(vertical = 14.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                SelectionMark(checked == true)
                if (detail != null)
                    IconButton(onClick = detail, enabled = enabled) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            stringResource(R.string.mi_details),
                        )
                    }
                else if (checked == null)
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        null,
                        Modifier.padding(end = 8.dp),
                    )
            }
        }
    }

    @Composable
    private fun Custom() {
        val c = MaterialTheme.colorScheme
        Surface(shape = RoundedCornerShape(26.dp), color = c.primaryContainer) {
            Row(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = RoundedCornerShape(50), color = c.surface) {
                    Canvas(Modifier.size(40.dp).padding(10.dp)) {
                        drawArc(
                            c.primary,
                            180f,
                            180f,
                            false,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                        )
                        for (x in listOf(1.5.dp.toPx(), size.width - 1.5.dp.toPx())) drawLine(
                            c.primary,
                            Offset(x, center.y),
                            Offset(x, size.height * .84f),
                            4.dp.toPx(),
                            StrokeCap.Round,
                        )
                    }
                }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(
                        stringResource(R.string.mi_sound_id_headset_status),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        headsetLabel(this@MiSoundActivity, name),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(156.dp).padding(24.dp)) {
            repeat(41) { i ->
                val x = size.width * (i + .5f) / 41
                val h =
                    size.height *
                        (.07f +
                            .38f *
                                kotlin.math.abs(
                                    kotlin.math.sin(i * .48f) * kotlin.math.sin(i * .07854f)
                                ))
                drawLine(
                    if (i % 3 == 0) c.tertiary else c.primary,
                    Offset(x, center.y - h),
                    Offset(x, center.y + h),
                    size.width / 70,
                    StrokeCap.Round,
                )
            }
        }
        Tile(
            stringResource(R.string.mi_music_customized_sound_title),
            stringResource(R.string.mi_music_customized_sound_summary),
            last = false,
            enabled = name != null,
        ) {
            open(this@MiSoundActivity, MiSound.HEARING)
        }
        Tile(
            stringResource(R.string.mi_sound_id_function_name),
            stringResource(R.string.mi_sound_id_function_description),
            first = false,
            enabled = name != null,
        ) {
            open(this@MiSoundActivity, MiSound.SOUND_ID)
        }
    }

    @Composable
    private fun Profiles() {
        val device = name ?: return Text(stringResource(R.string.mi_connect))
        val selected =
            prefs.getString(
                if (hearing) "hearing_last" else MiSound.selection(device),
                if (hearing) "1" else "",
            )
        val enabled = !hearing || !prefs.getString(page, "").isNullOrEmpty()
        val ids = remember(revision, device) { profileIds() }
        fun choose(id: String) {
            if (select(page, id)) revision++
        }
        if (hearing) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                SwitchPreference(
                    object : SwitchPreferenceModel {
                        override val title =
                            getString(R.string.mi_music_open_customized_sound_title)
                        override val summary = {
                            getString(R.string.mi_music_open_customized_sound_summary)
                        }
                        override val checked = { enabled }
                        override val onCheckedChange: (Boolean) -> Unit = {
                            choose(if (it) selected.orEmpty() else "")
                        }
                    }
                )
            }
            CategoryTitle(stringResource(R.string.mi_music_sound_sample))
            listOf("1", "2", "3").forEach { id ->
                Tile(
                    label(id),
                    first = id == "1",
                    last = id == "3",
                    checked = id == selected,
                    enabled = enabled,
                    detail = { details = id },
                ) {
                    choose(id)
                }
            }
            if (ids.isNotEmpty())
                CategoryTitle(stringResource(R.string.mi_my_profiles))
        } else
            Tile(
                stringResource(R.string.mi_sound_id_no_effect_msg),
                last = ids.isEmpty(),
                checked = selected == "",
            ) {
                choose("")
            }
        ids.forEach { id ->
            Tile(
                profileName(id),
                first = hearing && id == ids.first(),
                last = id == ids.last(),
                checked = selected == id,
                enabled = enabled,
                detail = { details = id },
            ) {
                choose(id)
            }
        }
    }

    private fun label(id: String) =
        when (id) {
            "1" -> getString(R.string.mi_music_below_thirty_years, 30)
            "2" -> getString(R.string.mi_music_thirty_to_sixty_years, 30, 60)
            "3" -> getString(R.string.mi_music_upper_sixty_years, 60)
            else -> profileName(id)
        }

    private fun releasePreviewFocus() {
        if (previewMode == null) return
        previewMode = null
        controller.setListeningTest(null)
        audio.abandonAudioFocusRequest(focus)
    }

    private fun stopPreview() {
        preview?.release()
        preview = null
        previewId = null
        duration = 0
        position = 0f
        playing = false
        seeking = false
        releasePreviewFocus()
    }

    private fun setPreviewMode(id: String, processed: Boolean): Boolean {
        if (previewMode == processed) return true
        if (name == null || name != MiSound.headset(this)) return false
        if (
            previewMode == null &&
                audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        ) return false

        previewMode = processed
        val value = if ('#' in id) prefs.getString(id, "").orEmpty() else id
        return controller.setListeningTest(page) &&
            (!processed || controller.previewMiSound(page, value))
    }

    private fun togglePreview(id: String, processed: Boolean) {
        if (previewId != id) stopPreview()
        if (playing) {
            preview?.let {
                it.pause()
                position = maxOf(position, it.currentPosition.coerceIn(0, duration).toFloat())
            }
            playing = false
            releasePreviewFocus()
            return
        }
        if (!setPreviewMode(id, processed)) {
            stopPreview()
            return
        }
        runCatching {
                val loaded = preview
                if (loaded != null) {
                    if (position >= duration) position = 0f
                    loaded.start()
                    playing = true
                    return
                }

                val player = MediaPlayer()
                preview = player
                previewId = id
                player.setAudioAttributes(MiSound.MEDIA)
                player.setDataSource(
                    MiSound.ASSETS + (prefs.getString("$id.song", null) ?: "NightFever220311.aac")
                )
                player.setOnCompletionListener {
                    if (it === preview) {
                        playing = false
                        seeking = false
                        position = duration.toFloat()
                        releasePreviewFocus()
                    }
                }
                player.setOnErrorListener { failed, _, _ ->
                    if (failed === preview) stopPreview()
                    true
                }
                player.setOnSeekCompleteListener {
                    if (it === preview) {
                        position = it.currentPosition.coerceIn(0, duration).toFloat()
                        seeking = false
                    }
                }
                player.setOnPreparedListener {
                    if (it === preview) {
                        duration = it.duration.coerceAtLeast(0)
                        it.start()
                        playing = true
                    }
                }
                player.prepareAsync()
            }
            .onFailure { stopPreview() }
    }

    @Composable
    private fun Result(id: String) {
        fun back() {
            stopPreview()
            generated = null
            details = null
        }
        BackHandler(enabled = generated != null || details != null) { back() }
        val created = remember(id) { generated == id }
        val displayName = remember(id, revision) { label(id) }
        val data =
            remember(id) {
                when (id) {
                    "1",
                    "2",
                    "3" -> {
                        val shift = 3 * id.toInt()
                        FloatArray(12) {
                            when (it % 6) {
                                4 -> -42f + shift
                                5 -> -39f + shift
                                else -> -42f
                            }
                        }
                    }
                    else ->
                        prefs
                            .getString(if (hearing) id else "$id.curve", null)
                            ?.split(',')
                            ?.map { it.toFloat() }
                            ?.toFloatArray()
                }
            }
        SoundPage(
            if (!created) displayName
            else
                stringResource(
                    if (hearing) R.string.mi_sound_test_title
                    else R.string.mi_sound_id_effect_completed
                ),
            bottom = {
                Button(
                    enabled = name != null,
                    onClick = {
                        stopPreview()
                        if (select(page, id)) {
                            revision++
                            back()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Text(
                        stringResource(
                            if (hearing) R.string.mi_save_and_apply
                            else R.string.mi_sound_id_apply_effect_button
                        )
                    )
                }
            },
        ) {
            if (data != null) Curve(data)
            Previews(id)
            if ('#' in id) {
                Tile(displayName) { rename(id) }
                TextButton(
                    onClick = {
                        stopPreview()
                        confirmDelete(id)
                    }
                ) {
                    Text(
                        stringResource(
                            if (hearing) R.string.mi_music_delete_sound_title
                            else R.string.mi_sound_id_delete_effect_dialog_title
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Previews(id: String) {
        val active = previewId == id
        val isPlaying = active && playing
        val length = if (active) duration else 0
        var processed by remember(id) { mutableStateOf(false) }
        var dragPosition by remember(id, active) { mutableStateOf<Int?>(null) }
        LaunchedEffect(id, isPlaying, seeking, dragPosition != null) {
            if (!isPlaying || seeking || dragPosition != null) return@LaunchedEffect
            val player = preview?.takeIf { previewId == id } ?: return@LaunchedEffect
            // Interpolate between confirmed positions at frame cadence. A late or
            // older audio timestamp can hold the thumb in place but cannot rewind it.
            val sampleInterval = 120_000_000L
            var sampleTime = withFrameNanos { it }
            if (preview !== player || !playing || seeking || dragPosition != null) return@LaunchedEffect
            var previous = position
            var target = maxOf(previous, player.currentPosition.coerceIn(0, duration).toFloat())
            while (true) {
                val now = withFrameNanos { it }
                if (preview !== player || !playing || seeking || dragPosition != null) break
                if (now - sampleTime >= sampleInterval) {
                    previous = target
                    target = maxOf(previous, player.currentPosition.coerceIn(0, duration).toFloat())
                    sampleTime = now
                }
                val fraction = (now - sampleTime).toFloat() / sampleInterval
                position = previous + (target - previous) * fraction
            }
        }

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    repeat(2) { index ->
                        val withProfile = index == 1
                        SegmentedButton(
                            selected = processed == withProfile,
                            enabled = name != null,
                            onClick = {
                                processed = withProfile
                                if (active && previewMode != null && !setPreviewMode(id, processed)) {
                                    stopPreview()
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index, count = 2),
                        ) {
                            Text(
                                stringResource(
                                    if (withProfile) R.string.mi_personal_sound
                                    else R.string.mi_original_sound
                                )
                            )
                        }
                    }
                }
                val displayPosition = dragPosition?.toFloat() ?: if (active) position else 0f
                Slider(
                    value = displayPosition,
                    onValueChange = { dragPosition = it.toInt() },
                    onValueChangeFinished = {
                        val target = dragPosition
                        dragPosition = null
                        if (target != null && previewId == id) {
                            position = target.toFloat()
                            seeking = true
                            // Seeking to the exact duration falls beyond the final AAC frame.
                            preview?.seekTo(
                                target.coerceAtMost(length - 1).toLong(),
                                MediaPlayer.SEEK_PREVIOUS_SYNC,
                            )
                        }
                    },
                    enabled = length > 0 && !seeking,
                    valueRange = 0f..length.coerceAtLeast(1).toFloat(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val seconds = (displayPosition / 1000).toInt()
                    Text(
                        remember(seconds) { "%d:%02d".format(seconds / 60, seconds % 60) },
                        style = MaterialTheme.typography.labelMedium,
                    )
                    FilledIconButton(
                        onClick = { togglePreview(id, processed) },
                        enabled = name != null && (!active || length > 0),
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            stringResource(
                                if (isPlaying) R.string.mi_preview_pause else R.string.mi_preview_play
                            ),
                        )
                    }
                    Text(
                        "%d:%02d".format(length / 60000, length / 1000 % 60),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }

    private fun confirmDelete(id: String) {
        PlatformDialog.Builder(this)
            .setTitle(
                if (hearing) R.string.mi_music_delete_sound_title
                else R.string.mi_sound_id_delete_effect_dialog_title
            )
            .setMessage(
                if (hearing) R.string.mi_music_sure_to_delete_sound_msg
                else R.string.mi_sound_id_delete_effect_dialog_msg
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.mi_music_delete) { _, _ -> deleteProfile(id) }
            .show()
    }

    private fun select(kind: String, id: String): Boolean {
        val name = MiSound.headset(this) ?: return false
        if (name != this.name) return false
        val value = if (id.contains('#')) prefs.getString(id, "")!! else id
        if (!controller.configureMiSound(kind, value)) return false
        val key = if (kind == MiSound.HEARING) "hearing_last" else MiSound.selection(name)
        if (kind != MiSound.HEARING || id.isNotEmpty()) prefs.edit().putString(key, id).apply()
        return true
    }

    private fun profileIds() =
        (1..prefs.getInt(page + "_count", 0)).map { "$page#$it" }.filter { prefs.contains(it) }

    private fun profileName(id: String): String {
        val number = prefs.getInt("$id.number", id.substringAfter('#').toInt())
        return prefs.getString("$id.name", null) ?: defaultProfileName(number)
    }

    private fun defaultProfileName(number: Int): String {
        val format =
            if (hearing) R.string.mi_music_sound_num
            else R.string.mi_sound_id_default_effect_name
        return getString(format, number.toString())
    }

    private fun rename(id: String) {
        stopPreview()
        val input =
            EditText(this).apply {
                setText(profileName(id))
                selectAll()
                setSingleLine()
            }
        val dialog =
            PlatformDialog.Builder(this)
                .setTitle(
                    if (page == MiSound.HEARING) R.string.mi_music_rename_for_sound
                    else R.string.mi_sound_id_rename_dialog_title
                )
                .setView(input)
                .setPositiveButton(R.string.mi_music_save, null)
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        dialog.getButton(PlatformDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            when {
                name.isEmpty() || name.any { it in "\\/:*?\"<>|()#" } ->
                    input.error = getString(R.string.mi_sound_id_rename_fail)
                name.length > 25 -> input.error = getString(R.string.mi_name_limit, 25)
                profileIds().any { it != id && name == profileName(it) } ->
                    input.error = getString(R.string.mi_sound_id_rename_repeat)
                else -> {
                    prefs.edit().putString("$id.name", name).apply()
                    dialog.dismiss()
                    revision++
                }
            }
        }
    }

    private fun deleteProfile(id: String) {
        stopPreview()
        generated = null
        details = null
        val editor = prefs.edit()
        if (page == MiSound.HEARING) {
            if (prefs.getString("hearing_last", null) == id) {
                if (
                    !prefs.getString(page, "").isNullOrEmpty() &&
                        !controller.configureMiSound(page, "1")
                )
                    return
                editor.putString("hearing_last", "1")
            }
        } else {
            val current = MiSound.headset(this)?.let(MiSound::selection)
            for ((key, value) in prefs.all) {
                if (key.startsWith(MiSound.selection("")) && value == id) {
                    if (key == current && !controller.configureMiSound(page, "")) return
                    editor.remove(key)
                }
            }
        }
        editor
            .remove(id)
            .remove("$id.name")
            .remove("$id.number")
            .remove("$id.song")
            .remove("$id.curve")
            .apply()
        revision++
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Equalizer() {
        val labels = resources.getStringArray(R.array.dirac_preset_pref_entries)
        val presets = resources.getStringArray(R.array.dirac_preset_pref_values)
        val frequencies =
            listOf("141", "234", "469", "844", "1.3K", "2.2K", "3.7K", "5.8K", "9K", "13.8K")
        var current by remember { mutableStateOf(MiSound.gains(prefs)) }
        var index by remember {
            mutableIntStateOf(
                if (prefs.getBoolean("mi_eq_manual", false)) 0
                else presets.indexOf(current).coerceAtLeast(0)
            )
        }
        var expanded by remember { mutableStateOf(false) }
        fun apply(i: Int, value: String) {
            val previous = current
            if (controller.configureMiSound(MiSound.PRESET, value)) {
                current = value
                index = i
                val edit = prefs.edit().putBoolean("mi_eq_manual", i == 0)
                if (i == 0) edit.putString(MiSound.CUSTOM, value)
                else if (previous !in presets) edit.putString(MiSound.CUSTOM, previous)
                edit.apply()
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { CategoryTitle(stringResource(R.string.mi_eq_adjust)) }
            TextButton(onClick = { apply(0, MiSound.FLAT) }) {
                Icon(Icons.Default.Refresh, null)
                Text(stringResource(R.string.mi_super_effect_eq_reset))
            }
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(vertical = 16.dp, horizontal = 10.dp)) {
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = labels[index],
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        modifier =
                            Modifier.fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        shape = RoundedCornerShape(18.dp),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                    ) {
                        labels.forEachIndexed { i, label ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    expanded = false
                                    apply(
                                        i,
                                        if (i == 0) MiSound.gains(prefs, MiSound.CUSTOM)
                                        else presets[i],
                                    )
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                val bands = current.split(',')
                Row(Modifier.fillMaxWidth()) {
                    frequencies.forEachIndexed { i, hz ->
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Band(hz, bands[i].toFloat()) { level ->
                                val values = current.split(',').toMutableList()
                                values[i] = level.toString().removeSuffix(".0")
                                apply(0, values.joinToString(","))
                            }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun Band(hz: String, value: Float, save: (Float) -> Unit) {
        val colors = MaterialTheme.colorScheme
        var drag by remember { mutableStateOf<Float?>(null) }
        val gain = drag ?: value
        val position =
            animateFloatAsState(
                gain,
                animationSpec =
                    if (drag != null) snap() else MaterialTheme.motionScheme.fastSpatialSpec(),
            )
        val commit by rememberUpdatedState(save)
        val pad = with(LocalDensity.current) { 14.dp.toPx() }
        fun fromY(y: Float, height: Int): Float {
            val raw = (6f - 12f * (y - pad) / (height - 2 * pad)).coerceIn(-6f, 6f)
            val base = kotlin.math.floor(raw)
            return base +
                when {
                    raw - base < .25f -> 0f
                    raw - base > .75f -> 1f
                    else -> .5f
                }
        }
        Canvas(
            Modifier.fillMaxWidth()
                .height(262.dp)
                .progressSemantics(gain, -6f..6f, 23)
                .semantics {
                    contentDescription = "$hz Hz"
                    setProgress { target ->
                        commit((target.coerceIn(-6f, 6f) * 2).roundToInt() / 2f)
                        true
                    }
                }
                .pointerInput(value, pad) { detectTapGestures { commit(fromY(it.y, size.height)) } }
                .pointerInput(value, pad) {
                    detectVerticalDragGestures(
                        onDragStart = { drag = fromY(it.y, size.height) },
                        onDragEnd = {
                            drag?.let(commit)
                            drag = null
                        },
                        onDragCancel = { drag = null },
                    ) { change, _ ->
                        change.consume()
                        drag = fromY(change.position.y, size.height)
                    }
                }
        ) {
            val width = 10.dp.toPx()
            val shown = drag ?: position.value.coerceIn(-6f, 6f)
            val y = center.y - (center.y - pad) * shown / 6
            drawLine(
                colors.surfaceContainerHighest,
                Offset(center.x, pad),
                Offset(center.x, size.height - pad),
                width,
                StrokeCap.Round,
            )
            if (shown != 0f)
                drawLine(colors.primary, center, Offset(center.x, y), width, StrokeCap.Round)
            drawLine(
                colors.onSurface.copy(alpha = .35f),
                Offset(center.x - width / 2, center.y),
                Offset(center.x + width / 2, center.y),
                1.dp.toPx(),
            )
            drawCircle(colors.primary, 6.dp.toPx(), Offset(center.x, y))
            drawCircle(colors.surface, 4.dp.toPx(), Offset(center.x, y))
        }
        Text(hz, fontSize = 10.sp, maxLines = 1)
        Text("%+d".format(gain.roundToInt()).replace("+0", "0"), fontSize = 12.sp, maxLines = 1)
    }

    companion object {
        fun open(context: Context, page: String) {
            context.startActivity(Intent(context, MiSoundActivity::class.java).setAction(page))
        }

        fun headsetLabel(context: Context, name: String?) =
            when (name) {
                null -> context.getString(R.string.mi_connect)
                "wired" -> context.getString(R.string.mi_sound_id_wired_analog_headset)
                "em006" -> context.getString(R.string.mi_music_dirac_mode_reduction_noise)
                "em033" -> context.getString(R.string.mi_music_dirac_mode_piston_typec)
                else -> name
            }
    }
}
