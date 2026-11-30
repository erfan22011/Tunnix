package com.tunnix.core.models

import android.content.Context
import android.os.Build

enum class AppLanguage(val code: String, val titleFa: String, val titleEn: String) {
    PERSIAN("fa", "فارسی", "Persian"),
    ENGLISH("en", "انگلیسی", "English");

    companion object {
        fun fromCode(code: String): AppLanguage {
            return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PERSIAN
        }

        fun getSystemDefaultLanguage(context: Context): AppLanguage {
            val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.resources.configuration.locales.get(0)
            } else {
                @Suppress("DEPRECATION")
                context.resources.configuration.locale
            }
            val lang = locale?.language?.lowercase() ?: ""
            return if (lang.startsWith("fa") || lang == "per" || lang == "fas") {
                PERSIAN
            } else {
                ENGLISH
            }
        }
    }
}
