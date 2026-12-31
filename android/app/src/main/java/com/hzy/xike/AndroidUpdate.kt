package com.hzy.xike

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray

internal object AndroidUpdate {
    private const val REPO = "h3y12/Xike"
    private val versionPattern = Regex("[0-9]{1,9}[.][0-9]{1,9}[.][0-9]{1,9}")
    private val order = compareBy<String>(
        { it.substringBefore('.').toInt() },
        { it.substringAfter('.').substringBefore('.').toInt() },
        { it.substringAfterLast('.').toInt() },
    )

    fun apkUrl(version: String) =
        "https://github.com/$REPO/releases/download/android-v$version/Xike-Android-$version.apk"

    // Windows and Android share the same releases feed. Only accept known APK paths.
    fun check(current: String, fetch: () -> Map<String, Set<String>>): String? {
        require(versionPattern.matches(current))
        for (attempt in 1..3) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            try {
                val releases = fetch().filterKeys { versionPattern.matches(it) }
                val latest = releases.keys.maxWithOrNull(order) ?: error("No Android release")
                if (order.compare(latest, current) <= 0) return null
                check(apkUrl(latest) in releases.getValue(latest)) { "Missing APK" }
                return latest
            } catch (failure: IOException) {
                if (attempt == 3) throw failure
                Thread.sleep(400L * attempt)
            }
        }
        error("No response")
    }

    fun fetch(): Map<String, Set<String>> {
        val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=30")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 6000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "Xike-Android")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val status = conn.responseCode
            if (status in 500..599 || status == 408) throw IOException("HTTP $status")
            check(status == 200) { "HTTP $status" }
            val items = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            val releases = mutableMapOf<String, Set<String>>()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (item.getBoolean("draft") || item.getBoolean("prerelease")) continue
                val tag = item.getString("tag_name")
                if (!tag.startsWith("android-v")) continue
                val assets = item.getJSONArray("assets")
                releases[tag.removePrefix("android-v")] = (0 until assets.length()).map {
                    assets.getJSONObject(it).getString("browser_download_url")
                }.toSet()
            }
            return releases
        } finally {
            conn.disconnect()
        }
    }
}
