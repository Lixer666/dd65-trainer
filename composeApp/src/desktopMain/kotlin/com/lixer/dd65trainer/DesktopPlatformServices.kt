package com.lixer.dd65trainer

import com.lixer.dd65trainer.model.AppConfig
import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.UpdateInfo
import com.lixer.dd65trainer.model.VClass
import com.lixer.dd65trainer.platform.ImportResult
import com.lixer.dd65trainer.platform.PlatformServices
import com.lixer.dd65trainer.updater.GitHubReleaseParser
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

class DesktopPlatformServices : PlatformServices {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val home = System.getProperty("user.home")
    private val configDir = File(home, ".config/dd65-trainer")
    private val dataDir = File(home, ".local/share/dd65-trainer")
    private val configFile = File(configDir, "config.json")
    private val customSamplesDir = File(dataDir, "samples")
    private val mixer = DesktopAudioMixer(customSamplesDir)
    private val startNanos = System.nanoTime()

    override val platformName: String = "Linux Desktop"
    override val appDataDir: String = dataDir.absolutePath

    override fun monotonicSec(): Double = (System.nanoTime() - startNanos) / 1_000_000_000.0

    override fun loadConfig(): AppConfig {
        configDir.mkdirs()
        if (!configFile.isFile) return AppConfig()
        return runCatching { json.decodeFromString<AppConfig>(configFile.readText()) }.getOrDefault(AppConfig())
    }

    override fun saveConfig(config: AppConfig) {
        configDir.mkdirs()
        val tmp = File(configDir, "config.json.tmp")
        tmp.writeText(json.encodeToString(config))
        Files.move(tmp.toPath(), configFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    override fun initAudio(fallbackSamples: Map<String, ByteArray>) {
        customSamplesDir.mkdirs()
        mixer.init(fallbackSamples)
    }

    override fun playDrum(lane: DrumLane, vclass: VClass, masterVolume: Float, padVolume: Float) {
        mixer.playDrum(lane, vclass, masterVolume, padVolume)
    }

    override fun playClick(strong: Boolean) {
        mixer.playClick(strong)
    }

    override fun customSamplesLoaded(): Int = mixer.customCount

    override fun reloadSamples() = mixer.reload()

    override fun releaseAudio() = mixer.release()

    override fun importSamples(onResult: (ImportResult) -> Unit) {
        SwingUtilities.invokeLater {
            val chooser = JFileChooser(File(home, "Downloads")).apply {
                dialogTitle = "Вибери папку з WAV або ZIP-архів (наприклад Yamaha DD-65.zip)"
                fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                fileFilter = FileNameExtensionFilter("ZIP архів семплів", "zip")
                isAcceptAllFileFilterUsed = true
            }
            if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return@invokeLater
            val picked = chooser.selectedFile ?: return@invokeLater
            val res = runCatching { importFromFile(picked) }.getOrElse {
                ImportResult(false, 0, "Помилка імпорту: ${it.message}")
            }
            mixer.reload()
            onResult(res)
        }
    }

    private fun importFromFile(picked: File): ImportResult {
        customSamplesDir.mkdirs()
        var count = 0
        val exactNames = DrumLane.entries.associateBy { "${it.id}.wav" }

        if (picked.isDirectory) {
            val files = picked.listFiles().orEmpty()
            for (f in files) {
                val lane = exactNames[f.name.lowercase()] ?: continue
                f.copyTo(File(customSamplesDir, "${lane.id}.wav"), overwrite = true)
                count++
            }
            if (count == 0) return ImportResult(false, 0, "У папці не знайдено файлів kick.wav, snare.wav, ...")
            return ImportResult(true, count, "Імпортовано $count/10 WAV із папки ${picked.name}")
        }

        if (picked.name.lowercase().endsWith(".zip")) {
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
            ZipFile(picked).use { zip ->
                val entries = zip.entries().toList()
                for ((laneId, suffixes) in zipMap) {
                    val match = entries.firstOrNull { entry ->
                        val lower = entry.name.lowercase().replace('\\', '/')
                        !entry.isDirectory && suffixes.any { lower.endsWith(it) }
                    } ?: continue
                    val dst = File(customSamplesDir, "$laneId.wav")
                    zip.getInputStream(match).use { input ->
                        FileOutputStream(dst).use { output -> input.copyTo(output) }
                    }
                    count++
                }
            }
            if (count == 0) return ImportResult(false, 0, "У ZIP не знайдено відповідних WAV семплів")
            return ImportResult(true, count, "Імпортовано $count/10 WAV із ${picked.name}")
        }

        return ImportResult(false, 0, "Вибери .zip архів або папку з 10 WAV файлами")
    }

    override suspend fun checkForUpdate(): UpdateInfo? {
        return runCatching {
            val conn = (URL("https://api.github.com/repos/${AppVersion.GITHUB_REPO}/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "dd65-trainer/${AppVersion.NAME}")
            }
            if (conn.responseCode != 200) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            GitHubReleaseParser.parseLatest(body, AppVersion.NAME) { name ->
                name.endsWith("-linux.tar.gz", ignoreCase = true)
            }
        }.getOrNull()
    }

    override suspend fun downloadAndInstallUpdate(
        info: UpdateInfo,
        onProgress: (Float) -> Unit,
    ): Result<String> = runCatching {
        dataDir.mkdirs()
        val archive = File(dataDir, info.assetName)
        val conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 60000
            setRequestProperty("User-Agent", "dd65-trainer/${AppVersion.NAME}")
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(archive).use { out ->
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

        // Verify SHA256 if published
        if (!info.sha256Url.isNullOrBlank()) {
            val shaText = runCatching { URL(info.sha256Url).readText() }.getOrNull().orEmpty()
            val expected = shaText.lineSequence()
                .firstOrNull { it.contains(info.assetName) || shaText.lines().size == 1 }
                ?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()
            if (!expected.isNullOrBlank() && expected.length == 64) {
                val actual = sha256(archive)
                check(actual == expected) { "SHA256 mismatch: $actual != $expected" }
            }
        }

        // Atomically replace files inside ~/.local/share/dd65-trainer/app
        val staging = File(dataDir, "update_staging")
        staging.deleteRecursively()
        staging.mkdirs()
        val proc = ProcessBuilder("tar", "-xzf", archive.absolutePath, "-C", staging.absolutePath).start()
        check(proc.waitFor() == 0) { "Не вдалося розпакувати ${info.assetName}" }

        val target = File(dataDir, "app")
        val backup = File(dataDir, "app.old")
        backup.deleteRecursively()
        if (target.exists()) target.renameTo(backup)
        staging.renameTo(target)
        archive.delete()
        "Оновлено до v${info.version} у ~/.local/share/dd65-trainer/app. Перезапусти програму!"
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
