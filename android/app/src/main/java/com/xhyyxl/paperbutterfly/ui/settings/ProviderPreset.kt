package com.xhyyxl.paperbutterfly.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.xhyyxl.paperbutterfly.R
import java.net.URI

internal enum class ProviderPreset(val label: String, val baseUrl: String, @DrawableRes val logo: Int? = null) {
    VOLCENGINE("火山引擎 · 方舟", "https://ark.cn-beijing.volces.com/api/v3", R.drawable.provider_volcengine),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com", R.drawable.provider_deepseek),
    ZHIPU("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", R.drawable.provider_zhipu),
    BAILIAN("阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", R.drawable.provider_bailian),
    QIANFAN("百度智能云 · 千帆", "https://qianfan.baidubce.com/v2", R.drawable.provider_qianfan),
    OPENAI("OpenAI", "https://api.openai.com/v1", R.drawable.provider_openai),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", R.drawable.provider_anthropic),
    CUSTOM("自定义", "");

    /**
     * Provider protocol that this preset speaks. Anthropic discovers models through the
     * native Models API; the others use the OpenAI-compatible `/models` endpoint.
     */
    val providerType: String
        get() = if (this == ANTHROPIC) "anthropic" else "openai_compatible"

    companion object {
        fun matching(baseUrl: String): ProviderPreset {
            val normalized = baseUrl.trim().trimEnd('/')
            if (normalized.equals("https://api.deepseek.com/v1", ignoreCase = true)) return DEEPSEEK
            return entries.firstOrNull { it.baseUrl.equals(normalized, ignoreCase = true) } ?: CUSTOM
        }
    }
}

@Composable
internal fun ProviderLogo(preset: ProviderPreset) {
    val modifier = Modifier.size(30.dp)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp))
        .padding(5.dp)
    if (preset.logo == null) {
        Icon(Icons.Outlined.Dns, null, modifier = modifier, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Image(painterResource(preset.logo), null, modifier = modifier)
    }
}

internal fun parseProviderUrl(value: String): URI? =
    runCatching { URI(value.trim().trimEnd('/')) }.getOrNull()?.takeIf {
        it.host != null && it.scheme?.lowercase() in listOf("http", "https")
    }

internal fun hasSameProviderOrigin(left: String, right: String): Boolean {
    val first = parseProviderUrl(left) ?: return false
    val second = parseProviderUrl(right) ?: return false
    val defaultPort = if (first.scheme.equals("https", ignoreCase = true)) 443 else 80
    return first.scheme.equals(second.scheme, ignoreCase = true) &&
        first.host.equals(second.host, ignoreCase = true) &&
        (first.port.takeIf { it != -1 } ?: defaultPort) == (second.port.takeIf { it != -1 } ?: defaultPort)
}
