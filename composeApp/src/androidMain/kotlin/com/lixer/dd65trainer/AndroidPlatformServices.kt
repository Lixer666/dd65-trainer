package com.lixer.dd65trainer

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.lixer.dd65trainer.model.AppConfig
import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.UpdateInfo
import com.lixer.dd65trainer.model.VClass
import com.lixer.dd65trainer.platform.ImportResult
import com.lixer.dd65trainer.platform.PlatformServices
import com.lixer.dd65trainer.updater.GitHubReleaseParser
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class AndroidPlatformServices(
    private val context: Context,
    private val launchSamplePicker: ((Uri?) -> Unit) -> Unit,
) : PlatformServices {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("dd65_trainer", Context.MODE_PRIVATE)
    private val customSamplesDir = File(context.filesDir, "samples")
    private val fallbackSamplesDir = File(context.cacheDir, "fallback_samples")

    private var soundPool: SoundPool? = null
    private val soundIds = mutableMapOf<String, Int>()
    private var strongClickId = 0
    private var weakClickId = 0
    private var fallbackMap: Map<String, ByteArray> = emptyMap()
    private var customLoaded = 0

    override val platformName: String = "Android"
    override val appDataDir: String = context.filesDir.absolutePath

    override fun monotonicSec(): Double = SystemClock.elapsedRealtimeNanos() / 1_000_000_000.0

    override fun loadConfig(): AppConfig {
        val raw = prefs.getString("config_json", null) ?: return AppConfig()
        return runCatching { json.decodeFromString<AppConfig>(raw) }.getOrDefault(AppConfig())
    }

    override fun saveConfig(config: AppConfig) {
        prefs.edit().putString("config_json", json.encodeToString(config)).apply()
    }

    override fun initAudio(fallbackSamples: Map<String, ByteArray>) {
        fallbackMap = fallbackSamples
        customSamplesDir.mkdirs()
        fallbackSamplesDir.mkdirs()
        reloadSamples()
    }

    override fun reloadSamples() {
        soundPool?.release()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val pool = SoundPool.Builder()
            .setMaxStreams(16)
            .setAudioAttributes(attrs)
            .build()

        soundIds.clear()
        var custom = 0
        for (lane in DrumLane.entries) {
            val customFile = File(customSamplesDir, "${lane.id}.wav")
            val id = if (customFile.isFile && customFile.length() > 64) {
                custom++
                pool.load(customFile.absolutePath, 1)
            } else {
                val fb = fallbackMap[lane.id]
                if (fb != null) {
                    val tmp = File(fallbackSamplesDir, "${lane.id}.wav")
                    tmp.writeBytes(fb)
                    pool.load(tmp.absolutePath, 1)
                } else 0
            }
            if (id != 0) soundIds[lane.id] = id
        }

        val strongFile = File(fallbackSamplesDir, "_click_strong.wav")
        val weakFile = File(fallbackSamplesDir, "_click_weak.wav")
        strongFile.writeBytes(synthClickWav(1760.0, 0.55))
        weakFile.writeBytes(synthClickWav(1175.0, 0.38))
        strongClickId = pool.load(strongFile.absolutePath, 1)
        weakClickId = pool.load(weakFile.absolutePath, 1)

        soundPool = pool
        customLoaded = custom
    }

    override fun playDrum(lane: DrumLane, vclass: VClass, masterVolume: Float, padVolume: Float) {
        val pool = soundPool ?: return
        val id = soundIds[lane.id] ?: return
        val v = (masterVolume * vclass.volScale * padVolume).coerceIn(0f, 1f)
        if (v <= 0.005f) return
        pool.play(id, v, v, 1, 0, 1.0f)
    }

    override fun playClick(strong: Boolean) {
        val pool = soundPool ?: return
        val id = if (strong) strongClickId else weakClickId
        if (id != 0) pool.play(id, 0.85f, 0.85f, 2, 0, 1.0f)
    }

    override fun customSamplesLoaded(): Int = customLoaded

    override fun releaseAudio() {
        soundPool?.release()
        soundPool = null
    }

    override fun importSamples(onResult: (ImportResult) -> Unit) {
        launchSamplePicker { uri ->
            if (uri == null) return@launchSamplePicker
            val res = runCatching { importFromUri(uri) }.getOrElse {
                ImportResult(false, 0, "Помилка імпорту: ${it.message}")
            }
            reloadSamples()
            onResult(res)
        }
    }

    private fun importFromUri(uri: Uri): ImportResult {
        customSamplesDir.mkdirs()
        val zipMap = mapOf(
            "kick" to listOf("kick.wav", "bd/bassdrum001.wav"),
            "snare" to listOf("snare.wav", "sd/snaredrum_001.wav"),
            "hihat" to listOf("hihat.wav", "hh/hhcl001.wav"),
            "hihat_pedal" to listOf("hihat_pedal.wav", "hh/hhcl002.wav"),
            "tom_hi" to listOf("tom_hi.wav", "tom/tom_004.wav"),
            "tom_mid" to listOf("tom_mid.wav", "tom/tom_006.wav"),
            "tom_floor" to listOf("tom_floor.wav", "tom/tom_008.wav"),
            "crash" to listOf("crash.wav", "cymb/crash001.wav"),
            "ride" to listOf("ride.wav", "cymb/ride001.wav"),
            "splash" to listOf("splash.wav", "cymb/splash001.wav"),
        )
        var count = 0
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ZipInputStream(stream).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val lower = entry.name.lowercase().replace('\\', '/')
                    val matchedLane = zipMap.entries.firstOrNull { (_, suffixes) ->
                        suffixes.any { lower.endsWith(it) }
                    }?.key ?: continue
                    val dst = File(customSamplesDir, "$matchedLane.wav")
                    FileOutputStream(dst).use { out -> zis.copyTo(out) }
                    count++
                }
            }
        }
        if (count == 0) {
            return ImportResult(false, 0, "Вибери ZIP-архів із WAV-семплами (наприклад Yamaha DD-65.zip)")
        }
        return ImportResult(true, count, "Імпортовано $count/10 семплів!")
    }

    override suspend fun checkForUpdate(): UpdateInfo? {
        return runCatching {
            val conn = (URL("https://api.github.com/repos/${AppVersion.GITHUB_REPO}/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "dd65-trainer-android/${AppVersion.NAME}")
            }
            if (conn.responseCode != 200) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            GitHubReleaseParser.parseLatest(body, AppVersion.NAME) { name ->
                name.endsWith(".apk", ignoreCase = true)
            }
        }.getOrNull()
    }

    override suspend fun downloadAndInstallUpdate(
        info: UpdateInfo,
        onProgress: (Float) -> Unit,
    ): Result<String> = runCatching {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, info.assetName)
        val conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 60000
            setRequestProperty("User-Agent", "dd65-trainer-android/${AppVersion.NAME}")
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(apk).use { out ->
                val buf = ByteArray(16 * 1024)
                var got = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    got += n
                    if (total > 0) onProgress(got.toFloat() / total.toFloat())
                }
            }
        }
        val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            "Дозволь встановлення з цього джерела та натисни «Оновити» ще раз."
        } else {
            context.startActivity(intent)
            "Запущено встановлення ${info.assetName}"
        }
    }

    private fun synthClickWav(hz: Double, vol: Double): ByteArray {
        val sr = 44100
        val frames = (sr * 0.035).toInt()
        val dataSize = frames * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(sr)
        buf.putInt(sr * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        for (i in 0 until frames) {
            val env = exp(-i / (sr * 0.006))
            val v = (sin(2.0 * PI * hz * i / sr) * env * vol * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            buf.putShort(v)
        }
        return buf.array()
    }
}
