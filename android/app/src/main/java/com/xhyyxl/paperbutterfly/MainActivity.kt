package com.xhyyxl.paperbutterfly

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.ui.navigation.AppNavHost
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import com.xhyyxl.paperbutterfly.updates.UpdateDialog
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel

class MainActivity : ComponentActivity() {
    private val updates by viewModels<UpdateViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val language by AppLocalization.selection.collectAsState()
            val navigation = rememberNavController()
            PaperButterflyTheme {
                val update by updates.state.collectAsState()
                key(language) {
                    AppNavHost(updates, navigation)
                    update.prompt?.let { prompt ->
                        UpdateDialog(prompt, updates::defer, updates::download, updates::cancelDownload) {
                            updates.install(this)
                        }
                    }
                }
                LaunchedEffect(updates) {
                    withFrameNanos { }
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { updates.check() }
                }
            }
        }
    }
}
