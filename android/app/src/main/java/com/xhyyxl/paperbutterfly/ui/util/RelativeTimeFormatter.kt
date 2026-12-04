package com.xhyyxl.paperbutterfly.ui.util

import android.icu.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * 相对时间格式化，与 iOS 端 ConversationRelativeTimeFormatter 一致
 */
object RelativeTimeFormatter {

    fun format(timestampMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val intervalSeconds = maxOf(0L, (nowMillis - timestampMillis) / 1000)

        return when {
            intervalSeconds < 60 -> "刚刚"
            intervalSeconds < 3_600 -> "${intervalSeconds / 60} 分钟前"
            intervalSeconds < 86_400 -> "${intervalSeconds / 3_600} 小时前"
            intervalSeconds < 604_800 -> "${intervalSeconds / 86_400} 天前"
            else -> DateFormat.getInstanceForSkeleton("yMMdd", Locale.getDefault())
                .format(Date(timestampMillis))
        }
    }
}
