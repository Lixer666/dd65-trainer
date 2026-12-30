package com.lixer.dd65trainer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lixer.dd65trainer.AppVersion
import com.lixer.dd65trainer.engine.PlayAlongEngine
import com.lixer.dd65trainer.engine.PlaybackState
import com.lixer.dd65trainer.model.*
import com.lixer.dd65trainer.platform.PlatformServices
import dd65_trainer.composeapp.generated.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import kotlin.math.roundToInt

enum class AppScreen { MENU, GAME, FREEPLAY, SETTINGS }

@OptIn(ExperimentalResourceApi::class)
@Composable
fun TrainerApp(
    platform: PlatformServices,
    externalCommandTick: Pair<String, Int>? = null,
) {
    val scope = rememberCoroutineScope()
    val engine = remember { PlayAlongEngine() }

    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var selectedIdx by remember { mutableStateOf(0) }
    var screen by remember { mutableStateOf(AppScreen.MENU) }
    var config by remember { mutableStateOf(platform.loadConfig()) }
    var frameTick by remember { mutableStateOf(0L) }
    var nowSec by remember { mutableStateOf(platform.monotonicSec()) }
    var statusToast by remember { mutableStateOf<String?>(null) }
    var customSampleCount by remember { mutableStateOf(0) }

    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf(0f) }
    var updateMessage by remember { mutableStateOf<String?>(null) }

    // Apply config to engine initially
    LaunchedEffect(Unit) {
        engine.setSpeed(config.speedPercent)
        engine.guideSound = config.guideSound
        engine.guideVolume = config.guideVolume
        engine.metronome = config.metronome
        engine.countIn = config.countIn
        engine.listenRepeat = config.listenRepeat
        engine.isolation = Isolation.entries.firstOrNull { it.name == config.isolationName } ?: Isolation.ALL

        // Load fallback samples + songs.json from composeResources
        val fallbackMap = mutableMapOf<String, ByteArray>()
        for (lane in DrumLane.entries) {
            runCatching {
                fallbackMap[lane.id] = Res.readBytes("files/samples/${lane.id}.wav")
            }
        }
        platform.initAudio(fallbackMap)
        customSampleCount = platform.customSamplesLoaded()

        val jsonText = Res.readBytes("files/songs.json").decodeToString()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<List<SongJson>>(jsonText).map(Song::fromJson)
        songs = parsed
        selectedIdx = config.lastSongIndex.coerceIn(0, maxOf(0, parsed.size - 1))
        if (parsed.isNotEmpty()) engine.load(parsed[selectedIdx])

        // Silent non-intrusive update check on startup
        scope.launch {
            runCatching { platform.checkForUpdate() }.onSuccess { info ->
                if (info != null) availableUpdate = info
            }
        }
    }

    // 60+ FPS monotonic frame loop
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos {
                val t = platform.monotonicSec()
                nowSec = t
                engine.update(t)
                if (engine.pendingHits.isNotEmpty()) {
                    for (hit in engine.pendingHits) {
                        if (hit.playAudio) {
                            platform.playDrum(hit.lane, hit.vclass, engine.guideVolume, config.padVolume(hit.lane))
                        }
                    }
                    engine.pendingHits.clear()
                }
                if (engine.pendingClicks.isNotEmpty()) {
                    for (strong in engine.pendingClicks) platform.playClick(strong)
                    engine.pendingClicks.clear()
                }
                frameTick++
            }
        }
    }

    fun persistConfig(updated: AppConfig) {
        config = updated
        platform.saveConfig(updated)
    }

    fun startSong(idx: Int = selectedIdx) {
        val list = songs
        if (list.isEmpty()) return
        val safe = idx.coerceIn(0, list.size - 1)
        selectedIdx = safe
        engine.load(list[safe])
        engine.start(platform.monotonicSec())
        persistConfig(config.copy(lastSongIndex = safe))
        screen = AppScreen.GAME
    }

    fun nextSong() {
        if (songs.isEmpty()) return
        startSong((selectedIdx + 1) % songs.size)
    }

    // External command hook (e.g., Desktop media keys / MPRIS2)
    LaunchedEffect(externalCommandTick) {
        val cmd = externalCommandTick?.first ?: return@LaunchedEffect
        val t = platform.monotonicSec()
        when (cmd) {
            "playpause" -> if (screen == AppScreen.GAME) engine.togglePause(t) else if (screen == AppScreen.MENU) startSong()
            "next" -> nextSong()
            "stop" -> { engine.stop(); screen = AppScreen.MENU }
        }
    }

    val colorScheme = darkColorScheme(
        background = Palette.Bg,
        surface = Palette.Panel,
        primary = Palette.Text,
        onPrimary = Palette.Bg,
        onBackground = Palette.Text,
        onSurface = Palette.Text,
    )

    MaterialTheme(colorScheme = colorScheme) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Palette.Bg)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val t = platform.monotonicSec()
                    when (ev.key) {
                        Key.Spacebar -> {
                            if (screen == AppScreen.GAME) engine.togglePause(t)
                            else if (screen == AppScreen.MENU) startSong()
                            true
                        }
                        Key.Escape -> {
                            when (screen) {
                                AppScreen.GAME -> { engine.stop(); screen = AppScreen.MENU }
                                AppScreen.FREEPLAY, AppScreen.SETTINGS -> screen = AppScreen.MENU
                                AppScreen.MENU -> return@onPreviewKeyEvent false
                            }
                            true
                        }
                        Key.Zero, Key.Backspace, Key.MoveHome -> {
                            if (screen == AppScreen.GAME) { startSong(selectedIdx); true } else false
                        }
                        Key.DirectionLeft -> if (screen == AppScreen.GAME) { engine.seekBars(-1, t); true } else false
                        Key.DirectionRight -> if (screen == AppScreen.GAME) { engine.seekBars(1, t); true } else false
                        Key.N -> if (screen == AppScreen.GAME) { nextSong(); true } else false
                        Key.G -> {
                            engine.guideSound = !engine.guideSound
                            persistConfig(config.copy(guideSound = engine.guideSound)); true
                        }
                        Key.M -> {
                            engine.metronome = !engine.metronome
                            persistConfig(config.copy(metronome = engine.metronome)); true
                        }
                        Key.R -> {
                            engine.listenRepeat = !engine.listenRepeat
                            persistConfig(config.copy(listenRepeat = engine.listenRepeat)); true
                        }
                        Key.V, Key.Tab -> {
                            persistConfig(config.copy(bigPadMap = !config.bigPadMap)); true
                        }
                        Key.F -> if (screen == AppScreen.MENU) { screen = AppScreen.FREEPLAY; true } else false
                        Key.One -> { engine.isolation = Isolation.ALL; persistConfig(config.copy(isolationName = Isolation.ALL.name)); true }
                        Key.Two -> { engine.isolation = Isolation.HANDS; persistConfig(config.copy(isolationName = Isolation.HANDS.name)); true }
                        Key.Three -> { engine.isolation = Isolation.KICK_SNARE; persistConfig(config.copy(isolationName = Isolation.KICK_SNARE.name)); true }
                        Key.Four -> { engine.isolation = Isolation.HIHAT; persistConfig(config.copy(isolationName = Isolation.HIHAT.name)); true }
                        Key.LeftBracket -> if (screen == AppScreen.GAME) { engine.setLoopA(); true } else false
                        Key.RightBracket -> if (screen == AppScreen.GAME) { engine.setLoopB(); true } else false
                        Key.Backslash -> if (screen == AppScreen.GAME) { engine.clearLoop(); true } else false
                        else -> false
                    }
                }
        ) {
            val isWide = maxWidth >= 780.dp

            Column(modifier = Modifier.fillMaxSize()) {
                // Keep reading frameTick so canvas and counters recompose smoothly
                @Suppress("UNUSED_EXPRESSION") frameTick

                TopBar(
                    engine = engine,
                    screen = screen,
                    availableUpdate = availableUpdate,
                    onOpenSettings = { screen = AppScreen.SETTINGS },
                    onBackMenu = { engine.stop(); screen = AppScreen.MENU },
                )

                when (screen) {
                    AppScreen.MENU -> MenuScreen(
                        songs = songs,
                        selectedIdx = selectedIdx,
                        isWide = isWide,
                        bigPadMap = config.bigPadMap,
                        customSampleCount = customSampleCount,
                        onSelect = { selectedIdx = it },
                        onStart = { startSong(selectedIdx) },
                        onToggleBig = { persistConfig(config.copy(bigPadMap = !config.bigPadMap)) },
                        onFreePlay = { screen = AppScreen.FREEPLAY },
                        onSettings = { screen = AppScreen.SETTINGS },
                    )

                    AppScreen.GAME -> GameScreen(
                        engine = engine,
                        nowSec = nowSec,
                        config = config,
                        isWide = isWide,
                        onPadTap = { lane ->
                            engine.registerManualHit(lane, VClass.N, platform.monotonicSec())
                            platform.playDrum(lane, VClass.N, engine.guideVolume, config.padVolume(lane))
                        },
                        onPause = { engine.togglePause(platform.monotonicSec()) },
                        onRestart = { startSong(selectedIdx) },
                        onExit = { engine.stop(); screen = AppScreen.MENU },
                        onSeek = { delta -> engine.seekBars(delta, platform.monotonicSec()) },
                        onNext = { nextSong() },
                        onUpdateConfig = { persistConfig(it) },
                    )

                    AppScreen.FREEPLAY -> FreePlayScreen(
                        engine = engine,
                        nowSec = nowSec,
                        onBack = { screen = AppScreen.MENU },
                        onPadTap = { lane ->
                            engine.registerManualHit(lane, VClass.N, platform.monotonicSec())
                            platform.playDrum(lane, VClass.N, engine.guideVolume, config.padVolume(lane))
                        },
                    )

                    AppScreen.SETTINGS -> SettingsScreen(
                        platform = platform,
                        config = config,
                        customSampleCount = customSampleCount,
                        availableUpdate = availableUpdate,
                        updateBusy = updateBusy,
                        updateProgress = updateProgress,
                        updateMessage = updateMessage,
                        statusToast = statusToast,
                        onBack = { screen = AppScreen.MENU },
                        onUpdateConfig = { persistConfig(it) },
                        onImportSamples = {
                            platform.importSamples { res ->
                                customSampleCount = platform.customSamplesLoaded()
                                statusToast = res.message
                            }
                        },
                        onCheckUpdate = {
                            scope.launch {
                                updateBusy = true
                                updateMessage = "Перевіряю GitHub Releases..."
                                val info = withContext(Dispatchers.Default) { platform.checkForUpdate() }
                                availableUpdate = info
                                updateMessage = if (info != null) "Доступна версія ${info.version}" else "Встановлено останню версію (v${AppVersion.NAME})"
                                updateBusy = false
                            }
                        },
                        onInstallUpdate = { info ->
                            scope.launch {
                                updateBusy = true
                                updateProgress = 0f
                                updateMessage = "Завантажую ${info.assetName}..."
                                val res = withContext(Dispatchers.Default) {
                                    platform.downloadAndInstallUpdate(info) { p -> updateProgress = p }
                                }
                                updateMessage = res.getOrElse { "Помилка: ${it.message}" }
                                updateBusy = false
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    engine: PlayAlongEngine,
    screen: AppScreen,
    availableUpdate: UpdateInfo?,
    onOpenSettings: () -> Unit,
    onBackMenu: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .background(Palette.Panel)
            .border(1.dp, Palette.Grid)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(5.dp).height(26.dp).background(Palette.Kick))
        Spacer(Modifier.width(10.dp))
        Text(
            "DD-65 TRAINER",
            color = Palette.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable(onClick = onBackMenu),
        )
        Spacer(Modifier.width(14.dp))
        if (screen == AppScreen.GAME && engine.song != null) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    engine.song!!.title.uppercase(),
                    color = Palette.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val lr = engine.listenRepeatLabel()
                val loopS = if (engine.hasLoop) "A${engine.loopA!! + 1}-B${engine.loopB!! + 1}" else "OFF"
                Text(
                    "BAR ${engine.currentBar() + 1}/${engine.song!!.bars} · ${engine.effBpm.roundToInt()} BPM (${engine.speedPercent}%) · LOOP $loopS" + (if (lr.isNotEmpty()) " · $lr" else ""),
                    color = if (lr == "REPEAT") Palette.Amber else Palette.Muted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                when (screen) {
                    AppScreen.MENU -> "ВИБІР ТРЕКУ · v${AppVersion.NAME}"
                    AppScreen.FREEPLAY -> "FREE PLAY"
                    AppScreen.SETTINGS -> "НАЛАШТУВАННЯ · v${AppVersion.NAME}"
                    AppScreen.GAME -> ""
                },
                color = Palette.Muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
        }

        if (availableUpdate != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(Palette.Green.copy(alpha = 0.16f))
                    .border(1.dp, Palette.Green, RoundedCornerShape(3.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text("ОНОВЛЕННЯ v${availableUpdate.version}", color = Palette.Green, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.width(8.dp))
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(3.dp))
                .background(Palette.Panel2)
                .border(1.dp, Palette.Grid, RoundedCornerShape(3.dp))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 9.dp, vertical = 5.dp)
        ) {
            Text("НАЛАШТ.", color = Palette.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun MenuScreen(
    songs: List<Song>,
    selectedIdx: Int,
    isWide: Boolean,
    bigPadMap: Boolean,
    customSampleCount: Int,
    onSelect: (Int) -> Unit,
    onStart: () -> Unit,
    onToggleBig: () -> Unit,
    onFreePlay: () -> Unit,
    onSettings: () -> Unit,
) {
    val content: @Composable (Modifier) -> Unit = { mod ->
        LazyColumn(
            modifier = mod
                .background(Palette.Panel)
                .border(1.dp, Palette.Grid)
                .padding(8.dp)
        ) {
            itemsIndexed(songs) { idx, song ->
                val sel = idx == selectedIdx
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .background(if (sel) Palette.Panel2 else Color.Transparent)
                        .clickable { onSelect(idx) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.width(4.dp).height(28.dp).background(if (sel) Palette.Kick else Color.Transparent))
                    Spacer(Modifier.width(10.dp))
                    Text("${(idx + 1).toString().padStart(2, '0')}", color = Palette.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(song.title, color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artist, color = Palette.Muted, fontSize = 11.sp)
                    }
                    Text("${song.bpm.roundToInt()} BPM · ${song.bars}B", color = if (sel) Palette.Text else Palette.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    val details: @Composable (Modifier) -> Unit = { mod ->
        val sg = songs.getOrNull(selectedIdx)
        Column(
            modifier = mod
                .background(Palette.Panel)
                .border(1.dp, Palette.Grid)
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (sg != null) {
                Text(sg.title.uppercase(), color = Palette.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${sg.artist} · ${sg.bpm.roundToInt()} BPM · ${sg.bars} тактів", color = Palette.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text(sg.blurb, color = Palette.Text.copy(alpha = 0.88f), fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TBtn("START", active = true, modifier = Modifier.weight(1f).height(42.dp), onClick = onStart)
                TBtn(if (bigPadMap) "ВЕЛИКА СХЕМА: ON" else "ВЕЛИКА СХЕМА", active = bigPadMap, modifier = Modifier.weight(1f).height(42.dp), onClick = onToggleBig)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TBtn("FREE PLAY", active = false, modifier = Modifier.weight(1f).height(38.dp), onClick = onFreePlay)
                TBtn("СЕМПЛИ / ОНОВЛЕННЯ", active = false, modifier = Modifier.weight(1f).height(38.dp), onClick = onSettings)
            }
            Text(
                if (customSampleCount > 0) "АКТИВНІ КОРИСТУВАЦЬКІ СЕМПЛИ ($customSampleCount/10)" else "FALLBACK СЕМПЛИ: FluidR3_GM Power Kit (10/10)",
                color = if (customSampleCount > 0) Palette.Green else Palette.Amber,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                "DD-65 Kit 01 · PLAY-ALONG (без MIDI) · v${AppVersion.NAME}",
                color = Palette.Muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }

    if (isWide) {
        Row(modifier = Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            content(Modifier.weight(0.48f).fillMaxHeight())
            details(Modifier.weight(0.52f).fillMaxHeight())
        }
    } else {
        Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content(Modifier.fillMaxWidth().weight(0.56f))
            details(Modifier.fillMaxWidth().weight(0.44f))
        }
    }
}

@Composable
private fun GameScreen(
    engine: PlayAlongEngine,
    nowSec: Double,
    config: AppConfig,
    isWide: Boolean,
    onPadTap: (DrumLane) -> Unit,
    onPause: () -> Unit,
    onRestart: () -> Unit,
    onExit: () -> Unit,
    onSeek: (Int) -> Unit,
    onNext: () -> Unit,
    onUpdateConfig: (AppConfig) -> Unit,
) {
    val stage: @Composable (Modifier) -> Unit = { mod ->
        Dd65StageCanvas(
            engine = engine,
            nowSec = nowSec,
            bigPadMap = config.bigPadMap,
            showApproachRings = true,
            modifier = mod,
            onPadTap = onPadTap,
        )
    }

    val controls: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod
                .background(Palette.Panel)
                .border(1.dp, Palette.Grid)
                .padding(10.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val lr = engine.listenRepeatLabel()
            if (lr.isNotEmpty()) {
                val pCol = if (lr == "LISTEN") Palette.Green else Palette.Amber
                Box(
                    modifier = Modifier.fillMaxWidth().border(1.dp, pCol).background(pCol.copy(alpha = 0.14f)).padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (lr == "LISTEN") "LISTEN · СЛУХАЙ ЗРАЗОК" else "REPEAT · ПОВТОРЮЙ САМ", color = pCol, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
            }

            // Beat cells
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val curBeat = engine.currentBeatInBar()
                val nBeats = maxOf(1, engine.bpb.roundToInt())
                for (i in 1..nBeats) {
                    val lit = engine.state == PlaybackState.RUNNING && !engine.inCountIn && i == curBeat
                    Box(
                        modifier = Modifier.weight(1f).height(28.dp).background(if (lit) Palette.Text else Palette.Panel2).border(1.dp, Palette.Grid),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$i", color = if (lit) Palette.Bg else Palette.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                }
            }

            // Transport row 1
            val paused = engine.state == PlaybackState.PAUSED
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TBtn(if (paused) "ГРАТИ" else "ПАУЗА", active = paused, modifier = Modifier.weight(1f).height(34.dp), onClick = onPause)
                TBtn("СПОЧАТКУ", active = false, modifier = Modifier.weight(1f).height(34.dp), onClick = onRestart)
                TBtn("ВИХІД", active = false, modifier = Modifier.weight(1f).height(34.dp), onClick = onExit)
            }
            // Transport row 2
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TBtn("<- ТАКТ", active = false, modifier = Modifier.weight(1f).height(30.dp), onClick = { onSeek(-1) })
                TBtn("ТАКТ ->", active = false, modifier = Modifier.weight(1f).height(30.dp), onClick = { onSeek(1) })
                TBtn("ДАЛІ", active = false, modifier = Modifier.weight(1f).height(30.dp), onClick = onNext)
            }

            // View toggle
            TBtn(if (config.bigPadMap) "СХЕМА DD-65 (ВЕЛИКА): ON [V]" else "СХЕМА DD-65 (ВЕЛИКА) [V]", active = config.bigPadMap, modifier = Modifier.fillMaxWidth().height(32.dp)) {
                onUpdateConfig(config.copy(bigPadMap = !config.bigPadMap))
            }

            // Isolations
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (iso in Isolation.entries) {
                    TBtn(iso.label, active = engine.isolation == iso, modifier = Modifier.weight(1f).height(29.dp), fontSize = 9) {
                        engine.isolation = iso
                        onUpdateConfig(config.copy(isolationName = iso.name))
                    }
                }
            }

            // Guide & Metronome
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TBtn(if (engine.guideSound) "GUIDE: ON [G]" else "GUIDE: OFF [G]", active = engine.guideSound, modifier = Modifier.weight(1f).height(32.dp)) {
                    engine.guideSound = !engine.guideSound
                    onUpdateConfig(config.copy(guideSound = engine.guideSound))
                }
                TBtn(if (engine.metronome) "METRO: ON [M]" else "METRO: OFF [M]", active = engine.metronome, modifier = Modifier.weight(1f).height(32.dp)) {
                    engine.metronome = !engine.metronome
                    onUpdateConfig(config.copy(metronome = engine.metronome))
                }
            }

            // Listen & Repeat, Loop, Count-in
            TBtn(if (engine.listenRepeat) "LISTEN & REPEAT 2+2: ON [R]" else "LISTEN & REPEAT 2+2 [R]", active = engine.listenRepeat, modifier = Modifier.fillMaxWidth().height(30.dp)) {
                engine.listenRepeat = !engine.listenRepeat
                onUpdateConfig(config.copy(listenRepeat = engine.listenRepeat))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TBtn(if (engine.hasLoop) "LOOP A-B: ON" else "LOOP A-B", active = engine.hasLoop, modifier = Modifier.weight(1f).height(30.dp)) {
                    engine.toggleLoop()
                }
                TBtn(if (engine.countIn) "COUNT-IN: ON" else "COUNT-IN: OFF", active = engine.countIn, modifier = Modifier.weight(1f).height(30.dp)) {
                    engine.countIn = !engine.countIn
                    onUpdateConfig(config.copy(countIn = engine.countIn))
                }
            }

            // Guide volume slider
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VOL", color = Palette.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(38.dp))
                Slider(
                    value = engine.guideVolume,
                    onValueChange = { engine.setGuideVol(it); onUpdateConfig(config.copy(guideVolume = engine.guideVolume)) },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Palette.Green, activeTrackColor = Palette.Green),
                )
                Text("${(engine.guideVolume * 100).roundToInt()}%", color = Palette.Text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(38.dp))
            }

            // Speed slider (40–100%)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SPD", color = Palette.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(38.dp))
                Slider(
                    value = engine.speedPercent.toFloat(),
                    valueRange = 40f..100f,
                    onValueChange = { engine.setSpeed(it.roundToInt()); onUpdateConfig(config.copy(speedPercent = engine.speedPercent)) },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Palette.Amber, activeTrackColor = Palette.Amber),
                )
                Text("${engine.speedPercent}%", color = Palette.Text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(38.dp))
            }
        }
    }

    if (isWide) {
        Row(modifier = Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            stage(Modifier.weight(0.68f).fillMaxHeight())
            controls(Modifier.weight(0.32f).fillMaxHeight())
        }
    } else {
        Column(modifier = Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stage(Modifier.fillMaxWidth().weight(0.58f))
            controls(Modifier.fillMaxWidth().weight(0.42f))
        }
    }
}

@Composable
private fun FreePlayScreen(
    engine: PlayAlongEngine,
    nowSec: Double,
    onBack: () -> Unit,
    onPadTap: (DrumLane) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TBtn("<- НАЗАД", active = false, modifier = Modifier.height(34.dp).padding(horizontal = 4.dp), onClick = onBack)
            Text("Натискай педи або педалі на схемі Yamaha DD-65 Kit 01", color = Palette.Muted, fontSize = 12.sp)
        }
        Dd65StageCanvas(
            engine = engine,
            nowSec = nowSec,
            bigPadMap = true,
            showApproachRings = false,
            modifier = Modifier.fillMaxSize(),
            onPadTap = onPadTap,
        )
    }
}

@Composable
private fun SettingsScreen(
    platform: PlatformServices,
    config: AppConfig,
    customSampleCount: Int,
    availableUpdate: UpdateInfo?,
    updateBusy: Boolean,
    updateProgress: Float,
    updateMessage: String?,
    statusToast: String?,
    onBack: () -> Unit,
    onUpdateConfig: (AppConfig) -> Unit,
    onImportSamples: () -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (UpdateInfo) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TBtn("<- НАЗАД", active = false, modifier = Modifier.height(34.dp), onClick = onBack)
            Text("НАЛАШТУВАННЯ · ${platform.platformName} · v${AppVersion.NAME}", color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }

        // Samples card
        Column(modifier = Modifier.fillMaxWidth().background(Palette.Panel).border(1.dp, Palette.Grid).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("СЕМПЛИ БАРАБАНІВ", color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(
                if (customSampleCount > 0) "Підключено користувацькі семпли: $customSampleCount / 10 (перекривають вбудований FluidR3_GM Power Kit)."
                else "Використовуються вбудовані fallback-семпли FluidR3_GM Power Kit (10/10).",
                color = Palette.Muted, fontSize = 12.sp,
            )
            Text("Папка даних: ${platform.appDataDir}/samples", color = Palette.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            TBtn("Імпортувати семпли (ZIP / папка WAV)", active = true, modifier = Modifier.height(38.dp), onClick = onImportSamples)
            if (statusToast != null) {
                Text(statusToast, color = Palette.Green, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }

        // Per-pad volume sliders
        Column(modifier = Modifier.fillMaxWidth().background(Palette.Panel).border(1.dp, Palette.Grid).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("БАЛАНС ГУЧНОСТІ ПО ПЕДАХ (щоб hihat_pedal не глушив kick/snare)", color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            for (lane in DrumLane.entries) {
                val vol = config.padVolume(lane)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${lane.code} ${lane.label}", color = lane.color(), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(120.dp))
                    Slider(
                        value = vol,
                        valueRange = 0f..1.3f,
                        onValueChange = { nv ->
                            val m = config.padVolumes.toMutableMap()
                            m[lane.id] = (nv * 100f).roundToInt() / 100f
                            onUpdateConfig(config.copy(padVolumes = m))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(vol * 100).roundToInt()}%", color = Palette.Text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(42.dp))
                }
            }
        }

        // Updates card
        Column(modifier = Modifier.fillMaxWidth().background(Palette.Panel).border(1.dp, Palette.Grid).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ОНОВЛЕННЯ (GitHub Releases: ${AppVersion.GITHUB_REPO})", color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("Поточна версія: v${AppVersion.NAME} (build ${AppVersion.CODE})", color = Palette.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TBtn("Перевірити оновлення", active = false, modifier = Modifier.height(36.dp), enabled = !updateBusy, onClick = onCheckUpdate)
                if (availableUpdate != null) {
                    TBtn("Оновити до v${availableUpdate.version}", active = true, modifier = Modifier.height(36.dp), enabled = !updateBusy) {
                        onInstallUpdate(availableUpdate)
                    }
                }
            }
            if (updateBusy && updateProgress > 0f) {
                LinearProgressIndicator(progress = { updateProgress }, modifier = Modifier.fillMaxWidth(), color = Palette.Green, trackColor = Palette.Grid)
            }
            if (updateMessage != null) {
                Text(updateMessage, color = Palette.Amber, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            if (availableUpdate != null && availableUpdate.notes.isNotBlank()) {
                Text(availableUpdate.notes, color = Palette.Muted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun TBtn(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    fontSize: Int = 10,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (active) Palette.Text else Palette.Panel2
    val fg = if (active) Palette.Bg else if (enabled) Palette.Text else Palette.Muted
    Box(
        modifier = modifier
            .background(bg)
            .border(1.dp, if (active) Palette.Text else Palette.Grid)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = fg,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
