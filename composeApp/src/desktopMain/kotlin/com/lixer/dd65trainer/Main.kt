package com.lixer.dd65trainer

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.lixer.dd65trainer.ui.TrainerApp
import java.awt.Toolkit

private fun setLinuxWmClass(name: String) {
    runCatching {
        val toolkit = Toolkit.getDefaultToolkit()
        val field = toolkit.javaClass.getDeclaredField("awtAppClassName")
        field.isAccessible = true
        field.set(toolkit, name)
    }
}

fun main() {
    setLinuxWmClass("DD65Trainer")
    val platform = DesktopPlatformServices()
    Runtime.getRuntime().addShutdownHook(Thread { platform.releaseAudio() })

    application {
        Window(
            onCloseRequest = {
                platform.releaseAudio()
                exitApplication()
            },
            title = "DD-65 Trainer v${AppVersion.NAME}",
            state = rememberWindowState(width = 1360.dp, height = 820.dp),
        ) {
            TrainerApp(platform = platform)
        }
    }
}
