package com.xhyyxl.paperbutterfly

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.xhyyxl.paperbutterfly.ui.navigation.AppNavHost
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PaperButterflyTheme {
                AppNavHost()
            }
        }
    }
}
