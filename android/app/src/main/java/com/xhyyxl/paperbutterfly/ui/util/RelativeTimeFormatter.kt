package com.xhyyxl.paperbutterfly.ui.util

import android.icu.text.DateFormat
import android.icu.text.RelativeDateTimeFormatter
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.appText
import java.util.Date

/**
 * 相对时间格式化，与 iOS 端 ConversationRelativeTimeFormatter 一致
 */
object RelativeTimeFormatter {

    fun format(timestampMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val intervalSeconds = maxOf(0L, (nowMillis - timestampMillis) / 1000)
        val language = AppLocalization.language
        if (language == AppLanguage.ENGLISH && intervalSeconds in 60L until 604_800L) {
            val (unit, quantity) = when {
                intervalSeconds < 3_600 -> RelativeDateTimeFormatter.RelativeUnit.MINUTES to intervalSeconds / 60
                intervalSeconds < 86_400 -> RelativeDateTimeFormatter.RelativeUnit.HOURS to intervalSeconds / 3_600
                else -> RelativeDateTimeFormatter.RelativeUnit.DAYS to intervalSeconds / 86_400
            }
            return RelativeDateTimeFormatter.getInstance(language.locale)
                .format(quantity.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
        }

        return when {
            intervalSeconds < 60 -> appText("刚刚")
            intervalSeconds < 3_600 -> "${intervalSeconds / 60} 分钟前"
            intervalSeconds < 86_400 -> "${intervalSeconds / 3_600} 小时前"
            intervalSeconds < 604_800 -> "${intervalSeconds / 86_400} 天前"
            else -> DateFormat.getInstanceForSkeleton("yMMdd", language.locale)
                .format(Date(timestampMillis))
        }
    }
}
