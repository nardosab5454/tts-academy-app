package com.example.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/**
 * Security helpers for sensitive clipboard handling, log PII redaction, and safe SQL LIKE escaping.
 */
object SecurityUtils {
  private const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"

  /**
   * Copies sensitive values (such as single-use student access codes) to the system clipboard
   * while flagging the ClipData as sensitive so Android 13+ hides plaintext previews and
   * discourages clipboard history/cloud sync exposure.
   */
  fun copySensitiveText(context: Context, label: String, value: String) {
    if (value.isEmpty()) return
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value).apply {
      description.extras = PersistableBundle().apply {
        val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          ClipDescription.EXTRA_IS_SENSITIVE
        } else {
          EXTRA_IS_SENSITIVE_COMPAT
        }
        putBoolean(sensitiveKey, true)
      }
    }
    manager.setPrimaryClip(clip)
  }

  /**
   * Redacts email addresses in production logs so user PII is not emitted in cleartext to logcat.
   */
  fun redactEmail(email: String?): String {
    val clean = email?.trim().orEmpty()
    val atIdx = clean.indexOf('@')
    if (atIdx <= 0) return if (clean.isEmpty()) "none" else "***"
    val local = clean.substring(0, atIdx)
    val domain = clean.substring(atIdx + 1)
    val visiblePrefix = local.take(1)
    return "${visiblePrefix}***@$domain"
  }

  /**
   * Escapes SQLite LIKE wildcard characters (%, _, \) so user search queries match literally.
   */
  fun escapeSqlLikeQuery(raw: String, maxLength: Int = 120): String {
    return raw.trim()
      .take(maxLength)
      .replace("\\", "\\\\")
      .replace("%", "\\%")
      .replace("_", "\\_")
  }
}
