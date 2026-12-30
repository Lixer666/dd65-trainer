package com.lixer.dd65trainer

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.lixer.dd65trainer.ui.TrainerApp

class MainActivity : ComponentActivity() {
    private var pendingPickerCallback: ((Uri?) -> Unit)? = null
    private lateinit var platform: AndroidPlatformServices

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingPickerCallback
        pendingPickerCallback = null
        cb?.invoke(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform = AndroidPlatformServices(this) { cb ->
            pendingPickerCallback = cb
            openDocument.launch(arrayOf("application/zip", "application/x-zip-compressed", "audio/wav", "*/*"))
        }
        setContent {
            TrainerApp(platform = platform)
        }
    }

    override fun onDestroy() {
        platform.releaseAudio()
        super.onDestroy()
    }
}
