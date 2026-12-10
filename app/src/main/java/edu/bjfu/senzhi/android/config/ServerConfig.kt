package edu.bjfu.senzhi.android.config

import android.content.Context

data class ServerPreset(
    val label: String,
    val description: String,
    val url: String
)

object ServerConfig {
    private const val PREFS_NAME = "senzhi_webview_prefs"
    private const val KEY_BASE_URL = "mobile_web_url"

    const val DEFAULT_MOBILE_URL = "http://81.70.16.110:8080/#/m"

    val PRESETS: List<ServerPreset> = listOf(
        ServerPreset(
            label = "云端演示服 (81.70.16.110:8080)",
            description = "默认开箱即用，手机/模拟器均可直接访问公网部署版",
            url = "http://81.70.16.110:8080/#/m"
        ),
        ServerPreset(
            label = "模拟器 · Vite 开发服 (5173)",
            description = "电脑运行 npm run dev -- --host 时使用",
            url = "http://10.0.2.2:5173/#/m"
        ),
        ServerPreset(
            label = "ADB 端口转发 · Vite (5173)",
            description = "执行 adb reverse tcp:5173 tcp:5173 后使用（绕过防火墙/代理）",
            url = "http://127.0.0.1:5173/#/m"
        ),
        ServerPreset(
            label = "模拟器 · 本地 Tomcat (8080)",
            description = "前后端打包合入本地 Tomcat 8080 时使用",
            url = "http://10.0.2.2:8080/#/m"
        ),
        ServerPreset(
            label = "模拟器 · 本地后端 (2008)",
            description = "Tomcat 部署在 backend-1.0-SNAPSHOT 时使用",
            url = "http://10.0.2.2:2008/backend-1.0-SNAPSHOT/#/m"
        )
    )

    fun getMobileUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_BASE_URL, null)?.trim()
        return if (!saved.isNullOrEmpty()) saved else DEFAULT_MOBILE_URL
    }

    fun saveMobileUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeUrl(rawUrl)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_BASE_URL, normalized).apply()
        return normalized
    }

    fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return DEFAULT_MOBILE_URL
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return if (withScheme.contains("#")) {
            withScheme
        } else {
            "${withScheme.trimEnd('/')}/#/m"
        }
    }
}
