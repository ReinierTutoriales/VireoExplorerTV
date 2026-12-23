package com.reiniertutoriales.vireoexplorertv

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.ListItem
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MediaViewer(
    entry: Entry,
    sourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
    sidecars: List<Entry> = emptyList(),
    siblings: List<Entry> = emptyList(),
    defaultCaptionSize: Int = 1,
    onClose: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val playlist = remember(entry.uri, siblings) {
        val playable = siblings.filter { item ->
            !item.directory && mediaMime(item.name, item.mime).let { it.startsWith("video/") || it.startsWith("audio/") }
        }.map { it.copy(mime = mediaMime(it.name, it.mime)) }
        if (playable.any { it.uri == entry.uri }) playable else listOf(entry)
    }
    var currentIndex by remember(entry.uri, playlist) {
        mutableIntStateOf(playlist.indexOfFirst { it.uri == entry.uri }.coerceAtLeast(0))
    }
    val activeEntry = playlist.getOrElse(currentIndex) { entry }

    var error by remember(playlist) { mutableStateOf<String?>(null) }
    var subtitleError by remember(activeEntry.uri) { mutableStateOf<String?>(null) }
    val prefs = remember { context.getSharedPreferences("playback_positions", android.content.Context.MODE_PRIVATE) }
    // Sidecar subtitles matched to every playlist item, so each one starts with its own captions.
    val automaticSubtitles = remember(playlist, sidecars) {
        val candidates = sidecars.filter { !it.directory && subtitleMimeForName(it.name) != null }
        playlist.map { item ->
            candidates.filter { matchesSubtitle(item.name, it.name) }.take(16).mapNotNull { candidate ->
                subtitleMimeForName(candidate.name)?.let { mime ->
                    MediaItem.SubtitleConfiguration.Builder(candidate.uri).setMimeType(mime).setLabel(candidate.name).build()
                }
            }
        }
    }
    val folderSubtitleCandidates = remember(activeEntry.uri, sidecars) {
        sidecars.filter { !it.directory && subtitleMimeForName(it.name) != null }
    }
    var manualSubtitle by remember(activeEntry.uri) { mutableStateOf<MediaItem.SubtitleConfiguration?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }
                val mime = subtitleMimeForName(name.orEmpty())
                if (mime != null) {
                    manualSubtitle = MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(mime).setLabel(name ?: uri.lastPathSegment ?: "External subtitle")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
                    subtitleError = null
                } else subtitleError = context.getString(R.string.player_subtitle_unsupported)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                subtitleError = context.getString(R.string.player_subtitle_unreadable)
            }
        }
    }

    var player by remember(playlist) { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember(playlist) { mutableStateOf(false) }
    var wantsPlayback by remember(playlist) { mutableStateOf(true) }
    var ended by remember(playlist) { mutableStateOf(false) }
    var savedTrackParameters by remember(playlist) { mutableStateOf<androidx.media3.common.TrackSelectionParameters?>(null) }
    var durationMs by remember(playlist) { mutableLongStateOf(C.TIME_UNSET) }
    var buffering by remember(playlist) { mutableStateOf(false) }
    var seekable by remember(playlist) { mutableStateOf(false) }
    var firstFrame by remember(playlist) { mutableStateOf(false) }
    var captionPresent by remember(playlist) { mutableStateOf(false) }
    var captionsAtBottom by remember(playlist) { mutableStateOf(false) }
    var controlsHeight by remember { mutableIntStateOf(0) }
    // Diagnostics for the Info panel and the TV runtime tests; they do not change playback.
    var firstFrameMs by remember(playlist) { mutableLongStateOf(-1L) }
    var throughput by remember(playlist) { mutableStateOf<ActiveThroughput?>(null) }
    var allocator by remember(playlist) { mutableStateOf<DefaultAllocator?>(null) }
    var droppedFrames by remember(playlist) { mutableIntStateOf(0) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var modeSwitching by remember(playlist) { mutableStateOf(false) }
    var metadata by remember(playlist) { mutableStateOf(MediaMetadata.EMPTY) }
    var captionSize by remember(defaultCaptionSize) { mutableIntStateOf(defaultCaptionSize.coerceIn(0, 2)) }
    val captionFractions = listOf(0.04f, 0.0533f, 0.07f)
    val cinemaCaptionStyle = remember {
        CaptionStyleCompat(
            0xFFFFE600.toInt(), android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            android.graphics.Color.BLACK, android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        )
    }
    var panel by remember(playlist) { mutableStateOf(PlayerPanel.NONE) }
    var aspect by remember(playlist) { mutableIntStateOf(0) }
    var speedIndex by remember(playlist) { mutableIntStateOf(1) }
    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    val aspectModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )
    val aspectLabels = listOf(
        stringResource(R.string.player_fit),
        stringResource(R.string.player_zoom),
        stringResource(R.string.player_stretch)
    )
    LaunchedEffect(player, speedIndex) { player?.setPlaybackSpeed(speeds[speedIndex]) }
    var controlsVisible by remember(playlist) { mutableStateOf(true) }
    var tracks by remember(playlist) { mutableStateOf(Tracks.EMPTY) }
    fun mediaItemAt(index: Int): MediaItem {
        val automatic = automaticSubtitles.getOrElse(index) { emptyList() }
        val manual = manualSubtitle.takeIf { index == currentIndex }
        val subs = if (manual != null) automatic.filter { it.uri != manual.uri } + manual else automatic
        return MediaItem.Builder().setUri(playlist[index].uri).setMediaId(playlist[index].uri.toString())
            .setSubtitleConfigurations(subs).build()
    }
    LaunchedEffect(manualSubtitle, automaticSubtitles, player) {
        val p = player ?: return@LaunchedEffect
        val index = p.currentMediaItemIndex
        val currentConfig = p.currentMediaItem?.localConfiguration ?: return@LaunchedEffect
        if (index != currentIndex || currentConfig.uri != activeEntry.uri) return@LaunchedEffect
        val nextSubs = mediaItemAt(index).localConfiguration?.subtitleConfigurations.orEmpty()
        if (currentConfig.subtitleConfigurations != nextSubs) {
            val position = p.currentPosition
            p.setMediaItems(playlist.indices.map(::mediaItemAt), index, position)
            if (manualSubtitle != null) {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
            }
            p.prepare()
        }
    }
    var retry by remember(playlist) { mutableIntStateOf(0) }
    var interaction by remember(playlist) { mutableIntStateOf(0) }
    var playbackFailure by remember(playlist) { mutableStateOf<PlaybackException?>(null) }
    // One player and one MediaSession serve the whole folder: ExoPlayer keeps decoders across items,
    // preloads the next one and moves on by itself, and the session exposes next/previous to the system.
    LifecycleStartEffect(playlist, sourceFactory, retry) {
        var session: MediaSession? = null
        var active: ExoPlayer? = null
        fun stop() {
            active?.let {
                val resume = if (it.playbackState == Player.STATE_ENDED) 0L else resumePositionToSave(it.currentPosition, it.duration)
                playlist.getOrNull(it.currentMediaItemIndex)?.let { item ->
                    saveBoundedResumePosition(prefs, item.uri.toString(), resume)
                }
                wantsPlayback = playbackRequested(it.playWhenReady, modeSwitching, it.playbackState == Player.STATE_ENDED)
                modeSwitching = false
                if (playerView?.player === it) playerView?.player = null
                savedTrackParameters = it.trackSelectionParameters
                session?.release()
                session = null
                it.release()
            }
            active = null
            player = null
            allocator = null
            throughput = null
            playing = false
            buffering = false
            seekable = false
            firstFrame = false
            captionPresent = false
            metadata = MediaMetadata.EMPTY
            tracks = Tracks.EMPTY
        }
        fun start() {
            if (active != null) return
            var startedAt = SystemClock.elapsedRealtime()
            val startIndex = currentIndex.coerceIn(0, playlist.lastIndex)
            val position = prefs.getLong(playlist[startIndex].uri.toString(), 0L).coerceAtLeast(0L)
            firstFrameMs = -1L
            droppedFrames = 0
            val meter = ActiveThroughput()
            // Same allocator DefaultLoadControl creates by default, kept to read its size.
            val bufferAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            val load = DefaultLoadControl.Builder().setAllocator(bufferAllocator).build()
            val base = sourceFactory ?: androidx.media3.datasource.DefaultDataSource.Factory(context)
            val measured = androidx.media3.datasource.DataSource.Factory {
                base.createDataSource().apply { addTransferListener(meter) }
            }
            val builder = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setSeekBackIncrementMs(10000)
                .setSeekForwardIncrementMs(10000)
                .setLoadControl(load)
                .setMediaSourceFactory(
                    // Media3 1.11.2 must retain embedded cues that start before the user selects a track.
                    androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context).setDataSourceFactory(measured)
                )
            throughput = meter
            allocator = bufferAllocator
            val p = builder.build()
            active = p
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.setHandleAudioBecomingNoisy(true)
            // The next file's first seconds are buffered near the end of the current one.
            p.preloadConfiguration = ExoPlayer.PreloadConfiguration(NEXT_ITEM_PRELOAD_US)
            savedTrackParameters?.let { p.trackSelectionParameters = it }
            p.addListener(object : Player.Listener {
                override fun onMediaMetadataChanged(value: MediaMetadata) { metadata = value }
                override fun onPlaybackStateChanged(state: Int) {
                    buffering = state == Player.STATE_BUFFERING
                    ended = state == Player.STATE_ENDED
                    if (ended) controlsVisible = true
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady) modeSwitching = false
                    if (!modeSwitching) wantsPlayback = playWhenReady
                }
                override fun onEvents(player: Player, events: Player.Events) {
                    seekable = player.isCurrentMediaItemSeekable
                    durationMs = player.duration
                }
                override fun onTracksChanged(value: Tracks) { tracks = value }
                override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                    val index = p.currentMediaItemIndex
                    if (index == currentIndex || index !in playlist.indices) return
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        // The previous file finished; start the next one where it was left, if anywhere.
                        playlist.getOrNull(currentIndex)?.let { saveBoundedResumePosition(prefs, it.uri.toString(), 0L) }
                        val resume = prefs.getLong(playlist[index].uri.toString(), 0L)
                        if (resume > 0L) p.seekTo(resume)
                    }
                    currentIndex = index
                    startedAt = SystemClock.elapsedRealtime()
                    firstFrame = false
                    firstFrameMs = -1L
                    droppedFrames = 0
                    captionPresent = false
                    ended = false
                    metadata = p.mediaMetadata
                    tracks = p.currentTracks
                    error = null
                    playbackFailure = null
                    controlsVisible = true
                    interaction++
                }
                override fun onRenderedFirstFrame() {
                    if (!firstFrame) firstFrameMs = SystemClock.elapsedRealtime() - startedAt
                    firstFrame = true
                }
                override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                    captionPresent = cueGroup.cues.isNotEmpty()
                    captionsAtBottom = cueGroup.cues.any(::isBottomCue)
                }
                override fun onPlayerError(value: PlaybackException) {
                    playbackFailure = value
                    error = value.errorCodeName
                }
            })
            p.addAnalyticsListener(object : AnalyticsListener {
                override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) {
                    droppedFrames += count
                }
            })
            session = MediaSession.Builder(context, p).build()
            val resumePlayback = wantsPlayback
            p.setMediaItems(playlist.indices.map(::mediaItemAt), startIndex, position)
            p.playWhenReady = resumePlayback
            p.prepare()
            player = p
        }
        error = null
        playbackFailure = null
        try { start() } catch (e: Exception) {
            stop()
            error = e.localizedMessage ?: context.getString(R.string.player_init_failed)
        }
        onStopOrDispose { stop() }
    }
    fun pausePlayback(p: Player?) {
        // Media3 sends no state change if the HDMI switch already paused the player.
        modeSwitching = false
        wantsPlayback = false
        p?.pause()
    }
    fun togglePlayback(p: Player) {
        val atEnd = p.playbackState == Player.STATE_ENDED
        if (playbackRequested(p.playWhenReady, modeSwitching, atEnd)) {
            pausePlayback(p)
        } else {
            if (atEnd) p.seekToDefaultPosition()
            p.play()
        }
    }
    fun goTo(index: Int) {
        val p = player ?: return
        if (index !in playlist.indices || index == p.currentMediaItemIndex) return
        playlist.getOrNull(p.currentMediaItemIndex)?.let {
            saveBoundedResumePosition(prefs, it.uri.toString(), resumePositionToSave(p.currentPosition, p.duration))
        }
        p.seekTo(index, prefs.getLong(playlist[index].uri.toString(), 0L).coerceAtLeast(0L))
        // A playback error leaves the player idle; seeking alone would not load the next file.
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        controlsVisible = true
        interaction++
    }
    fun seekToTarget(p: Player?, targetMs: Long) {
        if (p == null || !p.isCurrentMediaItemSeekable) return
        p.seekTo(targetMs)
        interaction++
    }

    val controlsFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val panelButtonFocus = remember { PlayerPanel.entries.associateWith { FocusRequester() } }
    val errorFocus = remember { FocusRequester() }
    val surfaceFocus = remember { FocusRequester() }
    val video = activeEntry.mime.startsWith("video/") || tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
    val trackPanelOpen = panel != PlayerPanel.NONE && panel != PlayerPanel.INFO
    val hasAudioTracks = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
    val selectableVideoTracks = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        .sumOf { group -> (0 until group.length).count { group.isTrackSupported(it) } }
    LaunchedEffect(playing, controlsVisible, interaction, panel, video, error, subtitleError, buffering) {
        if (video && playing && controlsVisible && panel == PlayerPanel.NONE &&
            error == null && subtitleError == null && !buffering
        ) {
            delay(4000)
            controlsVisible = false
        }
    }
    LaunchedEffect(controlsVisible, player, error) {
        when {
            error != null -> errorFocus.requestFocus()
            !controlsVisible -> surfaceFocus.requestFocus()
            player != null -> controlsFocus.requestFocus()
        }
    }
    LaunchedEffect(panel, controlsVisible, player) {
        if (trackPanelOpen && controlsVisible && player != null) panelFocus.requestFocus()
    }
    // A rebuffer shows a centered status without covering the picture with the controls.
    LaunchedEffect(error, subtitleError) {
        if (error != null || subtitleError != null) controlsVisible = true
    }
    fun closePanel() {
        val closed = panel
        val wasTrackPanel = trackPanelOpen
        panel = PlayerPanel.NONE
        // Back to the button that opened the panel; it can be missing when the tracks changed meanwhile.
        if (wasTrackPanel && !panelButtonFocus.getValue(closed).requestFocus()) controlsFocus.requestFocus()
    }
    fun togglePanel(target: PlayerPanel) {
        controlsVisible = true
        interaction++
        if (panel == target) closePanel() else panel = target
    }
    fun selectTrack(p: Player, group: Tracks.Group, index: Int) {
        val language = group.getTrackFormat(index).language
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .apply {
                // The override covers this file only; the language preference carries over to the next ones.
                if (language != null && group.type == C.TRACK_TYPE_AUDIO) setPreferredAudioLanguage(language)
                if (language != null && group.type == C.TRACK_TYPE_TEXT) setPreferredTextLanguage(language)
            }.build()
        closePanel()
    }
    fun launchSubtitlePicker() {
        closePanel()
        try { picker.launch(arrayOf("*/*")) }
        catch (_: Exception) { subtitleError = context.getString(R.string.player_subtitle_picker_unavailable) }
    }
    BackHandler {
        when {
            subtitleError != null -> subtitleError = null
            panel != PlayerPanel.NONE -> closePanel()
            video && controlsVisible && error == null && playing -> controlsVisible = false
            else -> onClose()
        }
    }

    val colors = MaterialTheme.colorScheme
    val selectedDesc = stringResource(R.string.player_selected)
    val unsupportedAudio = remember(tracks) {
        unsupportedAudioCodecs(tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
            (0 until group.length).map { group.isTrackSupported(it) to (group.getTrackFormat(it).sampleMimeType ?: "audio") }
        })
    }
    // Make a silent file explain itself once instead of hiding the cause in the Info panel.
    LaunchedEffect(unsupportedAudio) {
        if (unsupportedAudio != null) { controlsVisible = true; interaction++ }
    }
    // Leave ordinary frame pacing, speed and surface changes to Media3.
    LaunchedEffect(player, playerView, firstFrame, ended, durationMs, speedIndex) {
        val p = player ?: return@LaunchedEffect
        val view = playerView ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT < 31 || !firstFrame || ended || !p.playWhenReady || speeds[speedIndex] != 1f) {
            return@LaunchedEffect
        }
        val fps = p.videoFormat?.frameRate ?: return@LaunchedEffect
        val surface = (view.videoSurfaceView as? SurfaceView)?.holder?.surface ?: return@LaunchedEffect
        var manual = false
        try {
            val manager = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            val preference = manager?.matchContentFrameRateUserPreference ?: return@LaunchedEffect
            if (frameRateSwitch(Build.VERSION.SDK_INT, preference, p.duration, fps) != FrameRateSwitch.ALWAYS) return@LaunchedEffect
            val changed = requestMovieMode(view, surface, fps) {
                modeSwitching = true
                // Drain the renderer command before the app votes on the same surface.
                p.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                manual = true
                p.pause()
                val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
                p.createMessage { _, _ -> ready.complete(Unit) }.send()
                kotlinx.coroutines.withTimeoutOrNull(1000L) { ready.await() } != null &&
                    modeSwitching && player === p && p.playerError == null
            }
            if (changed) delay(2000L)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            // A removed display or surface must not break playback.
        } finally {
            if (player === p && manual) {
                p.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            }
            if (player === p && modeSwitching) {
                modeSwitching = false
                if (wantsPlayback && p.playerError == null && p.playbackState != Player.STATE_ENDED) p.play()
            }
        }
    }
    var videoFps by remember(activeEntry.uri) { mutableFloatStateOf(0f) }
    var displayHz by remember(activeEntry.uri) { mutableFloatStateOf(0f) }
    var bufferedMs by remember(activeEntry.uri) { mutableLongStateOf(0L) }
    var bufferBytes by remember(activeEntry.uri) { mutableLongStateOf(0L) }
    var readRate by remember(activeEntry.uri) { mutableLongStateOf(0L) }
    LaunchedEffect(panel, player) {
        val active = player ?: return@LaunchedEffect
        while (panel == PlayerPanel.INFO) {
            bufferedMs = active.totalBufferedDuration
            bufferBytes = allocator?.totalBytesAllocated?.toLong() ?: 0L
            readRate = throughput?.bytesPerSecond() ?: 0L
            videoFps = active.videoFormat?.frameRate ?: 0f
            displayHz = playerView?.display?.mode?.refreshRate ?: 0f
            delay(1000L)
        }
    }
    val captionLift = with(LocalDensity.current) { (controlsHeight - CONTROLS_FADE.roundToPx()).coerceAtLeast(0).toFloat() }
    val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: activeEntry.name
    Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
            val p = player
            val isFirstDown = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
            if (event.type == KeyEventType.KeyUp && p is ExoPlayer && p.isScrubbingModeEnabled) p.isScrubbingModeEnabled = false
            when (event.key) {
                Key.MediaPlayPause -> {
                    if (isFirstDown) {
                        p?.let(::togglePlayback)
                        controlsVisible = true
                        interaction++
                    }
                    true
                }
                Key.MediaPlay -> {
                    if (isFirstDown) { p?.play(); controlsVisible = true; interaction++ }
                    true
                }
                Key.MediaPause -> {
                    if (isFirstDown) {
                        pausePlayback(p)
                        controlsVisible = true
                        interaction++
                    }
                    true
                }
                Key.MediaFastForward -> {
                    if (event.type == KeyEventType.KeyDown) {
                        if (event.nativeKeyEvent.repeatCount > 0 && p is ExoPlayer) p.isScrubbingModeEnabled = true
                        if (p?.isCurrentMediaItemSeekable == true) p.seekForward()
                        controlsVisible = true
                        interaction++
                    }
                    true
                }
                Key.MediaRewind -> {
                    if (event.type == KeyEventType.KeyDown) {
                        if (event.nativeKeyEvent.repeatCount > 0 && p is ExoPlayer) p.isScrubbingModeEnabled = true
                        if (p?.isCurrentMediaItemSeekable == true) p.seekBack()
                        controlsVisible = true
                        interaction++
                    }
                    true
                }
                Key.MediaNext -> {
                    if (isFirstDown) goTo(currentIndex + 1)
                    true
                }
                Key.MediaPrevious -> {
                    if (isFirstDown) goTo(currentIndex - 1)
                    true
                }
                Key.Captions -> {
                    if (isFirstDown && p != null && error == null) togglePanel(PlayerPanel.SUBTITLES)
                    true
                }
                Key.MediaAudioTrack -> {
                    if (isFirstDown && hasAudioTracks && error == null) togglePanel(PlayerPanel.AUDIO)
                    true
                }
                Key.Info -> {
                    if (isFirstDown && error == null) togglePanel(PlayerPanel.INFO)
                    true
                }
                else -> if (!controlsVisible && event.key in listOf(
                        Key.DirectionCenter, Key.Enter, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight
                    )
                ) {
                    if (event.type == KeyEventType.KeyUp) {
                        if (event.key == Key.DirectionCenter || event.key == Key.Enter) p?.let(::togglePlayback)
                        else if (event.key == Key.DirectionLeft && p?.isCurrentMediaItemSeekable == true) p.seekBack()
                        else if (event.key == Key.DirectionRight && p?.isCurrentMediaItemSeekable == true) p.seekForward()
                        controlsVisible = true
                        interaction++
                    }
                    true
                } else {
                    if (event.type == KeyEventType.KeyDown) interaction++
                    false
                }
            }
        }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    playerView = this
                    useController = false
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(-1, -1)
                    subtitleView?.apply {
                        setStyle(cinemaCaptionStyle)
                        setApplyEmbeddedStyles(false)
                        setApplyEmbeddedFontSizes(false)
                        setBottomPaddingFraction(0.08f)
                    }
                }
            },
            update = {
                if (it.player !== player) it.player = player
                if (it.keepScreenOn != playing) it.keepScreenOn = playing
                if (it.resizeMode != aspectModes[aspect]) it.resizeMode = aspectModes[aspect]
                it.subtitleView?.apply {
                    setFractionalTextSize(captionFractions[captionSize])
                    // Bottom captions move above the controls; SRT, ASS and bitmap cues are positioned differently,
                    // so the whole view moves instead of its bottom padding. Captions placed higher stay put.
                    translationY = if (controlsVisible && captionsAtBottom) -captionLift else 0f
                }
            },
            onRelease = { it.player = null; it.keepScreenOn = false; playerView = null },
            modifier = Modifier.fillMaxSize()
        )
        if (!video) {
            val artwork = metadata.artworkData
            val cover by produceState<android.graphics.Bitmap?>(null, artwork) {
                value = null
                if (artwork != null && artwork.size <= 8 * 1024 * 1024) {
                    value = withContext(Dispatchers.IO) {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(artwork, 0, artwork.size, options)
                        if (options.outWidth <= 0 || options.outHeight <= 0) null
                        else {
                            var sample = 1
                            while (maxOf(options.outWidth, options.outHeight) / sample > 1024) sample *= 2
                            BitmapFactory.decodeByteArray(artwork, 0, artwork.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.Center).fillMaxWidth().padding(start = 56.dp, end = 56.dp, bottom = 160.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp)
            ) {
                Box(
                    Modifier.weight(1f).aspectRatio(1f).background(colors.surface, VireoCardShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bitmap = cover
                    if (bitmap != null) {
                        Image(bitmap.asImageBitmap(), contentDescription = activeEntry.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    } else {
                        Icon(painterResource(R.drawable.symbol_music_note), null, modifier = Modifier.size(100.dp), tint = colors.primary)
                    }
                }
                Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 2)
                    metadata.artist?.toString()?.let { Text(it, style = MaterialTheme.typography.titleLarge, maxLines = 2) }
                    metadata.albumTitle?.toString()?.let {
                        Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 2)
                    }
                    if (playlist.size > 1) {
                        Text(stringResource(R.string.player_playlist_position, currentIndex + 1, playlist.size),
                            style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        if (!controlsVisible) Box(Modifier.fillMaxSize().focusRequester(surfaceFocus).focusable())

        // Loading state stays centered and visible even while the controls are hidden.
        val status = when {
            error != null -> null
            modeSwitching -> stringResource(R.string.player_matching_refresh)
            buffering -> stringResource(R.string.player_buffering)
            video && !firstFrame && !ended -> stringResource(R.string.player_waiting_video)
            else -> null
        }
        if (status != null && panel == PlayerPanel.NONE) {
            Text(
                status,
                modifier = Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f), VireoPillShape)
                    .padding(horizontal = 28.dp, vertical = 14.dp),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface
            )
        }

        if (video && (controlsVisible || error != null)) {
            Column(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                    .padding(start = 56.dp, end = 56.dp, top = 32.dp, bottom = 56.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                unsupportedAudio?.let {
                    Text(stringResource(R.string.player_audio_unsupported_notice, it),
                        style = MaterialTheme.typography.bodyLarge, color = colors.error, maxLines = 2)
                }
                if (playlist.size > 1) {
                    Text(stringResource(R.string.player_playlist_position, currentIndex + 1, playlist.size),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                }
            }
        }

        error?.let { technical ->
            val p = player
            Column(
                Modifier.align(Alignment.Center).widthIn(max = 720.dp).padding(horizontal = 32.dp)
                    .background(colors.surface, VireoCardShape)
                    .border(BorderStroke(1.dp, colors.border), VireoCardShape)
                    .padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val failure = playbackFailure
                Text(
                    stringResource(if (failure != null) playbackErrorMessage(failure.errorCode, sourceFactory != null) else R.string.player_error_unknown),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.error
                )
                Text(technical, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VireoButton(
                        text = stringResource(R.string.player_retry),
                        icon = R.drawable.symbol_refresh,
                        modifier = Modifier.focusRequester(errorFocus),
                        onClick = {
                            if (p != null && playbackFailure != null) {
                                error = null
                                playbackFailure = null
                                p.prepare()
                            } else retry++
                        }
                    )
                    VireoOutlinedButton(
                        text = stringResource(R.string.explorer_back),
                        icon = R.drawable.symbol_arrow_back,
                        onClick = onClose
                    )
                }
            }
        }

        val p = player
        if (controlsVisible && error == null) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onSizeChanged { controlsHeight = it.height }
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                    .padding(start = 56.dp, end = 56.dp, top = CONTROLS_FADE, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                subtitleError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                if (durationMs > 0) {
                    PlayerProgressRow(
                        player = p,
                        durationMs = durationMs,
                        playing = playing,
                        seekable = seekable && p != null,
                        interaction = interaction,
                        onSeekTo = { target -> seekToTarget(p, target) },
                        onInteraction = { interaction++ },
                        onSelect = { p?.let(::togglePlayback) }
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (playlist.size > 1) {
                        TransportButton(
                            R.drawable.symbol_skip_previous, stringResource(R.string.player_previous),
                            enabled = currentIndex > 0
                        ) { goTo(currentIndex - 1) }
                    }
                    TransportButton(R.drawable.symbol_replay_10, stringResource(R.string.player_seek_back), enabled = seekable) {
                        p?.seekBack()
                        interaction++
                    }
                    val showPause = wantsPlayback && !ended
                    TransportButton(
                        if (showPause) R.drawable.symbol_pause else R.drawable.symbol_play_arrow,
                        stringResource(if (showPause) R.string.player_pause else R.string.player_play),
                        modifier = Modifier.focusRequester(controlsFocus),
                        enabled = p != null,
                        primary = true
                    ) { p?.let(::togglePlayback) }
                    TransportButton(R.drawable.symbol_forward_10, stringResource(R.string.player_seek_forward), enabled = seekable) {
                        p?.seekForward()
                        interaction++
                    }
                    if (playlist.size > 1) {
                        TransportButton(
                            R.drawable.symbol_skip_next, stringResource(R.string.player_next),
                            enabled = currentIndex < playlist.lastIndex
                        ) { goTo(currentIndex + 1) }
                    }
                    Spacer(Modifier.weight(1f))
                    // Icon-only until focused, so every action fits without scrolling or clipping.
                    PlayerAction(
                        R.drawable.symbol_subtitles, stringResource(R.string.player_subtitles),
                        modifier = Modifier.focusRequester(panelButtonFocus.getValue(PlayerPanel.SUBTITLES)),
                        enabled = p != null
                    ) { togglePanel(PlayerPanel.SUBTITLES) }
                    if (hasAudioTracks) {
                        PlayerAction(
                            R.drawable.symbol_volume_up, stringResource(R.string.player_audio),
                            modifier = Modifier.focusRequester(panelButtonFocus.getValue(PlayerPanel.AUDIO))
                        ) { togglePanel(PlayerPanel.AUDIO) }
                    }
                    if (video && selectableVideoTracks > 1) {
                        PlayerAction(
                            R.drawable.symbol_movie, stringResource(R.string.player_video_tracks),
                            modifier = Modifier.focusRequester(panelButtonFocus.getValue(PlayerPanel.VIDEO))
                        ) { togglePanel(PlayerPanel.VIDEO) }
                    }
                    if (video) {
                        PlayerAction(R.drawable.symbol_aspect_ratio, aspectLabels[aspect]) {
                            aspect = (aspect + 1) % aspectModes.size
                            interaction++
                        }
                    }
                    PlayerAction(R.drawable.symbol_speed, speeds[speedIndex].toString() + "×", enabled = p != null) {
                        speedIndex = (speedIndex + 1) % speeds.size
                        interaction++
                    }
                    PlayerAction(R.drawable.symbol_info, stringResource(R.string.player_info)) {
                        togglePanel(PlayerPanel.INFO)
                    }
                }
            }
        }

        if (controlsVisible && error == null && panel != PlayerPanel.NONE) {
            Column(
                Modifier.align(Alignment.TopEnd)
                    .padding(top = 32.dp, end = 56.dp, bottom = 200.dp)
                    .width(440.dp)
                    .focusProperties {
                        // The D-pad stays inside the open panel; Back or a choice closes it.
                        onExit = {
                            if (requestedFocusDirection != FocusDirection.Enter && requestedFocusDirection != FocusDirection.Exit) {
                                cancelFocusChange()
                            }
                        }
                    }
                    .focusGroup()
                    .background(colors.surface.copy(alpha = 0.97f), VireoCardShape)
                    .border(BorderStroke(1.dp, colors.borderVariant), VireoCardShape)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(when (panel) {
                        PlayerPanel.SUBTITLES -> R.string.player_subtitles
                        PlayerPanel.AUDIO -> R.string.player_audio
                        PlayerPanel.VIDEO -> R.string.player_video_tracks
                        else -> R.string.player_info
                    }),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
                when (panel) {
                    PlayerPanel.INFO -> PlayerInfo(
                        tracks, video, firstFrame, captionPresent, selectedDesc,
                        PlaybackNumbers(firstFrameMs, readRate, bufferedMs, bufferBytes, droppedFrames, videoFps, displayHz)
                    )
                    PlayerPanel.SUBTITLES -> if (p != null) {
                        val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                        val captionLabels = listOf(
                            stringResource(R.string.player_caption_small),
                            stringResource(R.string.player_caption_medium),
                            stringResource(R.string.player_caption_large)
                        )
                        // The padding leaves room for the focus scale of the first and last rows.
                        LazyColumn(contentPadding = PaddingValues(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item(key = "off") {
                                PanelOption(
                                    stringResource(R.string.player_subtitles_off),
                                    selected = textGroups.none { it.isSelected },
                                    selectedDescription = selectedDesc,
                                    modifier = Modifier.focusRequester(panelFocus)
                                ) {
                                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                                    closePanel()
                                }
                            }
                            for ((groupIndex, group) in textGroups.withIndex()) {
                                for (i in 0 until group.length) {
                                    if (!group.isTrackSupported(i)) continue
                                    item(key = "text:$groupIndex:$i") {
                                        PanelOption(
                                            trackDisplayName(group.getTrackFormat(i), i),
                                            selected = group.isTrackSelected(i),
                                            selectedDescription = selectedDesc
                                        ) { selectTrack(p, group, i) }
                                    }
                                }
                            }
                            item(key = "size") { PanelSection(stringResource(R.string.player_caption_size)) }
                            for ((index, label) in captionLabels.withIndex()) {
                                item(key = "size:$index") {
                                    PanelOption(label, selected = captionSize == index, selectedDescription = selectedDesc) {
                                        captionSize = index
                                    }
                                }
                            }
                            if (folderSubtitleCandidates.isNotEmpty()) {
                                item(key = "folder") { PanelSection(stringResource(R.string.player_subtitle_folder)) }
                                items(folderSubtitleCandidates, key = { "file:" + it.uri }) { candidate ->
                                    PanelOption(
                                        candidate.name,
                                        selected = manualSubtitle?.uri == candidate.uri,
                                        selectedDescription = selectedDesc
                                    ) {
                                        subtitleMimeForName(candidate.name)?.let { mime ->
                                            manualSubtitle = MediaItem.SubtitleConfiguration.Builder(candidate.uri)
                                                .setMimeType(mime).setLabel(candidate.name)
                                                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
                                            subtitleError = null
                                        }
                                        closePanel()
                                    }
                                }
                            }
                            item(key = "picker") {
                                PanelOption(
                                    stringResource(R.string.player_subtitle_file),
                                    selected = false,
                                    selectedDescription = selectedDesc,
                                    onClick = ::launchSubtitlePicker
                                )
                            }
                        }
                    }
                    PlayerPanel.AUDIO, PlayerPanel.VIDEO -> if (p != null) {
                        val type = if (panel == PlayerPanel.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_VIDEO
                        val groups = tracks.groups.filter { it.type == type }
                        val automatic = p.trackSelectionParameters.overrides.keys.none { it.type == type }
                        // The padding leaves room for the focus scale of the first and last rows.
                        LazyColumn(contentPadding = PaddingValues(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item(key = "auto") {
                                PanelOption(
                                    stringResource(R.string.player_automatic),
                                    selected = automatic,
                                    selectedDescription = selectedDesc,
                                    modifier = Modifier.focusRequester(panelFocus)
                                ) {
                                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                        .clearOverridesOfType(type)
                                        .setTrackTypeDisabled(type, false).build()
                                    closePanel()
                                }
                            }
                            for ((groupIndex, group) in groups.withIndex()) {
                                for (i in 0 until group.length) {
                                    val supported = group.isTrackSupported(i)
                                    item(key = "$type:$groupIndex:$i") {
                                        val format = group.getTrackFormat(i)
                                        PanelOption(
                                            trackDisplayName(format, i),
                                            selected = !automatic && group.isTrackSelected(i),
                                            selectedDescription = selectedDesc,
                                            supporting = if (supported) describeTrack(format)
                                            else stringResource(R.string.player_track_unsupported, describeTrack(format)),
                                            enabled = supported
                                        ) { selectTrack(p, group, i) }
                                    }
                                }
                            }
                        }
                    }
                    PlayerPanel.NONE -> Unit
                }
            }
        }
    }
}

private enum class PlayerPanel { NONE, SUBTITLES, AUDIO, VIDEO, INFO }

private const val NEXT_ITEM_PRELOAD_US = 5_000_000L
private val CONTROLS_FADE = 80.dp

/** Whether a cue sits in the lower part of the picture, where the controls would cover it. */
internal fun isBottomCue(cue: Cue): Boolean = when {
    cue.line == Cue.DIMEN_UNSET -> true
    cue.lineType == Cue.LINE_TYPE_NUMBER -> cue.line < 0f
    else -> cue.line >= 0.6f
}

/** Near the end a file counts as watched and reopens from the start, as in Kodi and Plex. */
internal fun resumePositionToSave(positionMs: Long, durationMs: Long): Long {
    val position = positionMs.coerceAtLeast(0L)
    return if (durationMs > 0L && position >= durationMs * 95 / 100) 0L else position
}

private data class PlaybackNumbers(
    val firstFrameMs: Long,
    val readBytesPerSecond: Long,
    val bufferedMs: Long,
    val bufferBytes: Long,
    val droppedFrames: Int,
    val videoFps: Float,
    val displayHz: Float
)

@Composable
private fun TransportButton(
    icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        modifier = modifier.size(if (primary) 64.dp else 52.dp),
        enabled = enabled,
        colors = if (primary) {
            IconButtonDefaults.colors(containerColor = colors.primary, contentColor = colors.onPrimary)
        } else IconButtonDefaults.colors()
    ) {
        Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(if (primary) 32.dp else 26.dp))
    }
}

/** Secondary player action: an icon that shows its label while focused. */
@Composable
internal fun PlayerAction(
    icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(VireoPillShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = colors.surfaceVariant.copy(alpha = 0.8f),
            contentColor = colors.onSurface
        )
    ) {
        Row(
            Modifier.height(52.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
            if (focused) {
                Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PanelSection(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun PanelOption(
    text: String,
    selected: Boolean,
    selectedDescription: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    ListItem(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        headlineContent = { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (supporting != null) {
            { Text(supporting, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        trailingContent = if (selected) {
            { Icon(painterResource(R.drawable.symbol_check), contentDescription = selectedDescription, modifier = Modifier.size(20.dp)) }
        } else null
    )
}

// Technical diagnostics for the Info panel; it holds no focusable controls.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun PlayerInfo(
    tracks: Tracks,
    video: Boolean,
    firstFrame: Boolean,
    captionPresent: Boolean,
    selectedDesc: String,
    numbers: PlaybackNumbers
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (numbers.firstFrameMs >= 0) Text(stringResource(R.string.player_stat_first_frame, numbers.firstFrameMs))
        if (numbers.readBytesPerSecond > 0) {
            Text(stringResource(R.string.player_stat_read_speed, Formatter.formatShortFileSize(context, numbers.readBytesPerSecond)))
        }
        Text(stringResource(R.string.player_stat_buffer, numbers.bufferedMs / 1000, Formatter.formatShortFileSize(context, numbers.bufferBytes)))
        if (video) {
            Text(stringResource(R.string.player_stat_dropped, numbers.droppedFrames))
            if (numbers.videoFps > 0f && numbers.displayHz > 0f) {
                Text(stringResource(R.string.player_stat_frame_rate,
                    String.format(Locale.ROOT, "%.3f", numbers.videoFps), String.format(Locale.ROOT, "%.2f", numbers.displayHz)))
            }
        }
        if (video) {
            Text(stringResource(if (firstFrame) R.string.player_video_rendered else R.string.player_video_not_rendered))
        }
        if (video && tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO } &&
            tracks.groups.none { group -> group.type == C.TRACK_TYPE_VIDEO && (0 until group.length).any { group.isTrackSupported(it) } }
        ) {
            Text(stringResource(R.string.player_no_supported_video), color = colors.error)
        }
        if (tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } &&
            tracks.groups.none { group -> group.type == C.TRACK_TYPE_AUDIO && (0 until group.length).any { group.isTrackSupported(it) } }
        ) {
            Text(stringResource(R.string.player_no_supported_audio), color = colors.error)
        }
        if (tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }) {
            Text(stringResource(if (captionPresent) R.string.player_subtitle_active else R.string.player_subtitle_inactive))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO || it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT }) { group ->
                for (i in 0 until group.length) {
                    val selected = group.isTrackSelected(i)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selected) {
                            Icon(
                                painterResource(R.drawable.symbol_check),
                                contentDescription = selectedDesc,
                                modifier = Modifier.size(18.dp),
                                tint = colors.primary
                            )
                        }
                        Text(
                            if (group.isTrackSupported(i)) describeTrack(group.getTrackFormat(i))
                            else stringResource(R.string.player_track_unsupported, describeTrack(group.getTrackFormat(i))),
                            color = if (selected) colors.primary else colors.onSurface,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

internal fun trackDisplayName(format: Format, index: Int): String {
    val language = format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }?.let { tag ->
        Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault())
            .takeIf { it.isNotBlank() }?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: tag
    }
    return listOfNotNull(format.label?.takeIf { it.isNotBlank() }, language).distinct().joinToString(" · ")
        .ifEmpty { "Track ${index + 1}" }
}

internal fun subtitleMimeForName(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "srt" -> MimeTypes.APPLICATION_SUBRIP
    "ass", "ssa" -> MimeTypes.TEXT_SSA
    "vtt" -> MimeTypes.TEXT_VTT
    "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
    else -> null
}

internal fun playbackErrorMessage(code: Int, remote: Boolean): Int = when (code) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.player_error_network
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED ->
        if (remote) R.string.player_error_remote_read else R.string.player_error_read
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> R.string.player_error_permission
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> R.string.player_error_read
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> R.string.player_error_container_malformed
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> R.string.player_error_container_unsupported
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> R.string.player_error_codec
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> R.string.player_error_decoder
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> R.string.player_error_audio
    else -> R.string.player_error_unknown
}

private fun playbackTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun describeTrack(format: Format): String = buildList {
    add(format.sampleMimeType ?: "Unknown format")
    format.codecs?.let { add(it) }
    if (format.width > 0 && format.height > 0) add(format.width.toString() + "×" + format.height)
    if (format.frameRate > 0) add(format.frameRate.toString() + " fps")
    if (format.channelCount > 0) add(format.channelCount.toString() + " ch")
    if (format.sampleRate > 0) add(format.sampleRate.toString() + " Hz")
    if (format.averageBitrate >= 1000) add((format.averageBitrate / 1000).toString() + " kb/s")
    format.language?.let { add(it) }
}.joinToString(" · ")

internal fun matchesSubtitle(mediaName: String, subtitleName: String): Boolean {
    if (subtitleMimeForName(subtitleName) == null) return false
    val media = mediaName.substringBeforeLast('.')
    val caption = subtitleName.substringBeforeLast('.')
    return media.isNotBlank() && (caption.equals(media, ignoreCase = true) ||
        caption.startsWith("$media.", ignoreCase = true))
}

private const val RESUME_LRU_ORDER_KEY = "_lru_order"

internal fun reconstructOrderedResumeMap(rawPositions: Map<String, Long>, encodedOrder: String?): LinkedHashMap<String, Long> {
    val ordered = LinkedHashMap<String, Long>()
    if (!encodedOrder.isNullOrBlank()) {
        for (line in encodedOrder.lineSequence()) {
            val key = line.trim()
            val pos = rawPositions[key]
            if (key.isNotEmpty() && key != RESUME_LRU_ORDER_KEY && pos != null && pos > 0L) {
                ordered[key] = pos
            }
        }
    }
    for ((k, v) in rawPositions) {
        if (k != RESUME_LRU_ORDER_KEY && k !in ordered && v > 0L) ordered[k] = v
    }
    return ordered
}

internal fun trimResumePositions(entries: Map<String, Long>, updatedKey: String, updatedPosition: Long, maxEntries: Int = 200): Map<String, Long> {
    val result = LinkedHashMap<String, Long>()
    for ((k, v) in entries) {
        if (k != updatedKey && k != RESUME_LRU_ORDER_KEY && v > 0L) result[k] = v
    }
    if (updatedPosition > 0L) result[updatedKey] = updatedPosition
    while (result.size > maxEntries) {
        val oldest = result.keys.firstOrNull() ?: break
        result.remove(oldest)
    }
    return result
}

internal fun loadRecentResumeUris(context: android.content.Context, limit: Int = 6): List<Pair<Uri, Long>> {
    val prefs = context.getSharedPreferences("playback_positions", android.content.Context.MODE_PRIVATE)
    val raw = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
    val ordered = reconstructOrderedResumeMap(raw, prefs.getString(RESUME_LRU_ORDER_KEY, null))
    return ordered.entries.toList().asReversed().take(limit).mapNotNull { (uriStr, pos) ->
        runCatching { Uri.parse(uriStr) to pos }.getOrNull()
    }
}

internal fun clearAllResumePositions(context: android.content.Context) {
    context.getSharedPreferences("playback_positions", android.content.Context.MODE_PRIVATE).edit().clear().apply()
}

private fun saveBoundedResumePosition(prefs: android.content.SharedPreferences, uriKey: String, position: Long) {
    val raw = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
    val ordered = reconstructOrderedResumeMap(raw, prefs.getString(RESUME_LRU_ORDER_KEY, null))
    val trimmed = trimResumePositions(ordered, uriKey, position, 200)
    val editor = prefs.edit().clear()
    for ((k, v) in trimmed) editor.putLong(k, v)
    editor.putString(RESUME_LRU_ORDER_KEY, trimmed.keys.joinToString("\n"))
    editor.apply()
}

@Composable
private fun PlayerProgressRow(
    player: Player?,
    durationMs: Long,
    playing: Boolean,
    seekable: Boolean,
    interaction: Int,
    onSeekTo: (targetMs: Long) -> Unit,
    onInteraction: () -> Unit,
    onSelect: () -> Unit
) {
    var positionMs by remember(player) { mutableLongStateOf(player?.currentPosition?.coerceAtLeast(0L) ?: 0L) }
    // Target chosen with the D-pad; the player seeks only when the key is released.
    var targetMs by remember(player) { mutableStateOf<Long?>(null) }
    LaunchedEffect(player, playing, interaction) {
        val active = player ?: return@LaunchedEffect
        while (true) {
            positionMs = active.currentPosition.coerceAtLeast(0L)
            if (!playing) break
            delay(500L)
        }
    }
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.weight(1f)) {
            val target = targetMs
            VireoSeekBar(
                progress = (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat(),
                targetProgress = target?.let { (it.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat() },
                enabled = seekable,
                onStep = { forward, repeats ->
                    val delta = seekStepMs(repeats)
                    val base = targetMs ?: positionMs
                    targetMs = (if (forward) base + delta else base - delta).coerceIn(0L, durationMs)
                    onInteraction()
                },
                onStepEnd = {
                    targetMs?.let { value ->
                        targetMs = null
                        positionMs = value
                        onSeekTo(value)
                    }
                },
                onSelect = onSelect
            )
            if (target != null) {
                val fraction = (target.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()
                val offsetMs = target - positionMs
                Text(
                    playbackTime(target) + "  " + (if (offsetMs < 0) "−" else "+") + playbackTime(kotlin.math.abs(offsetMs)),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.align(BiasAlignment(fraction * 2f - 1f, -1f))
                        // Takes no height, so the controls do not move while the label is shown.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                            layout(placeable.width, 0) { placeable.place(0, -placeable.height - 12.dp.roundToPx()) }
                        }
                        .background(colors.surface, VireoPillShape)
                        .border(BorderStroke(1.dp, colors.primary), VireoPillShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }
        Text(playbackTime(positionMs) + " / " + playbackTime(durationMs), style = MaterialTheme.typography.titleLarge)
    }
}

/** Ten seconds per press; a held key moves thirty seconds per repeat after the fourth. */
internal fun seekStepMs(repeatCount: Int): Long = if (repeatCount >= 4) 30_000L else 10_000L
