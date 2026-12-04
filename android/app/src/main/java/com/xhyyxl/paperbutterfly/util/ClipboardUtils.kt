package com.xhyyxl.paperbutterfly.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.xhyyxl.paperbutterfly.R

/**
 * 剪贴板工具类
 */
object ClipboardUtils {
    /**
     * 复制文本到剪贴板
     */
    fun copyToClipboard(context: Context, text: String, label: String = context.getString(R.string.app_name)): Boolean {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false

            val clip = ClipData.newPlainText(label, text)
            clipboard.setPrimaryClip(clip)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 从剪贴板读取文本
     */
    fun getFromClipboard(context: Context): String? {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return null

            if (!clipboard.hasPrimaryClip()) {
                return null
            }

            val clip = clipboard.primaryClip
            if (clip == null || clip.itemCount == 0) {
                return null
            }

            clip.getItemAt(0)?.text?.toString()
        } catch (e: Exception) {
            null
        }
    }
}
