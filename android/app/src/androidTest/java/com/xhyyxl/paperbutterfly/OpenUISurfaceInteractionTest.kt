package com.xhyyxl.paperbutterfly

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.openui.OpenUICard
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class OpenUISurfaceInteractionTest {
    private lateinit var activity: ComponentActivity
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun find(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup)
            for (i in 0 until view.childCount) find(view.getChildAt(i))?.let {
                return it
            }
        return null
    }

    private fun evaluate(js: String): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        instrumentation.runOnMainSync {
            val web = find(activity.window.decorView)
            if (web == null) latch.countDown()
            else
                web.evaluateJavascript(js) {
                    result = it
                    latch.countDown()
                }
        }
        latch.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun waitFor(js: String): Boolean {
        val end = SystemClock.elapsedRealtime() + 10000
        do {
            if (evaluate(js) == "true") return true
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < end)
        return false
    }

    @Test
    fun packagedViewsWriteBackAndRespond() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val probes =
            JSONArray(
                assets.open("surface-interactions.json").bufferedReader().use { it.readText() }
            )
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity = it }
            var program by mutableStateOf("")
            instrumentation.runOnMainSync {
                activity.setContent {
                    if (program.isNotEmpty())
                        key(program) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                OpenUICard(program, true)
                            }
                        }
                }
            }
            for (i in 0 until probes.length()) {
                val p = probes.getJSONObject(i)
                instrumentation.runOnMainSync { program = p.getString("program") }
                assertTrue(p.getString("name") + " 未出现", waitFor(p.getString("ready")))
                evaluate("(function(){" + p.getString("action") + ";return true;})()")
                assertTrue(p.getString("name"), waitFor(p.getString("after")))
            }
            instrumentation.runOnMainSync { program = "" }
        }
    }
}
