package com.lixer.dd65trainer.platform

import com.lixer.dd65trainer.model.AppConfig
import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.UpdateInfo
import com.lixer.dd65trainer.model.VClass

data class ImportResult(
    val ok: Boolean,
    val importedCount: Int,
    val message: String,
)

interface PlatformServices {
    val platformName: String
    val appDataDir: String

    fun monotonicSec(): Double
    fun loadConfig(): AppConfig
    fun saveConfig(config: AppConfig)

    fun initAudio(fallbackSamples: Map<String, ByteArray>)
    fun playDrum(lane: DrumLane, vclass: VClass, masterVolume: Float, padVolume: Float)
    fun playClick(strong: Boolean)
    fun customSamplesLoaded(): Int
    fun reloadSamples()
    fun releaseAudio()

    fun importSamples(onResult: (ImportResult) -> Unit)

    suspend fun checkForUpdate(): UpdateInfo?
    suspend fun downloadAndInstallUpdate(
        info: UpdateInfo,
        onProgress: (Float) -> Unit,
    ): Result<String>
}
