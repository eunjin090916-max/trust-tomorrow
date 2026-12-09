package com.trusttomorrow.app.data

import android.content.Context
import com.trusttomorrow.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases에서 새 버전이 있는지 하루 몇 번만 확인한다 */
object Updates {
    data class Info(val version: String, val apkUrl: String)

    private val repo get() = BuildConfig.UPDATE_REPO

    /** 버전 비교: "1.2.10" > "1.2.9" */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").split(".").map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun apkUrl() = "https://github.com/$repo/releases/latest/download/TrustTomorrow.apk"

    /** 저장된 결과 (화면에 바로 보여 주기용) */
    fun cached(ctx: Context): Info? {
        val v = Store(ctx).updateVersion ?: return null
        return if (repo.isNotBlank() && isNewer(v, BuildConfig.VERSION_NAME)) Info(v, apkUrl()) else null
    }

    suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
        if (repo.isBlank()) return@withContext null
        val store = Store(ctx)
        if (System.currentTimeMillis() - store.updateCheckedMs < 6 * 3600_000L) return@withContext cached(ctx)
        runCatching {
            val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10000
                c.readTimeout = 10000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "TrustTomorrow-Android")
                if (c.responseCode != 200) return@runCatching
                val o = Json.parseToJsonElement(c.inputStream.bufferedReader().use { it.readText() }).jsonObject
                (o["tag_name"] as? JsonPrimitive)?.content?.removePrefix("v")?.let { store.updateVersion = it }
            } finally {
                c.disconnect()
            }
        }
        store.updateCheckedMs = System.currentTimeMillis()
        cached(ctx)
    }
}
