package com.xhyyxl.paperbutterfly

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.ui.navigation.AppNavHost
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import com.xhyyxl.paperbutterfly.updates.UpdateDialog
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val updates by viewModels<UpdateViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val language by AppLocalization.selection.collectAsState()
            val storeReady by produceState(false) {
                withContext(Dispatchers.IO) {
                    (application as PaperButterflyApplication).database.openHelper.readableDatabase
                }
                value = true
            }
            val navigation = rememberNavController()
            PaperButterflyTheme {
                if (!storeReady) {
                    Box(Modifier.fillMaxSize().background(colorResource(R.color.launch_background)),
                        contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.launch_brand), contentDescription = null,
                            modifier = Modifier.size(288.dp))
                        Text(if (language == AppLanguage.ENGLISH) "PaperButterfly" else "纸蝴蝶",
                            modifier = Modifier.offset(y = 44.dp),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colorResource(R.color.launch_wordmark))
                    }
                    return@PaperButterflyTheme
                }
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
