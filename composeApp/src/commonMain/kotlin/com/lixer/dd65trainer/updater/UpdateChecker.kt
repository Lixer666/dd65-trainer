package com.lixer.dd65trainer.updater

import com.lixer.dd65trainer.model.UpdateInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object SemVer {
    fun parse(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        return cleaned.split(".").map { it.toIntOrNull() ?: 0 }
    }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate)
        val b = parse(current)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }
}

object GitHubReleaseParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLatest(
        responseBody: String,
        currentVersion: String,
        assetPredicate: (String) -> Boolean,
    ): UpdateInfo? {
        val root = json.parseToJsonElement(responseBody).jsonObject
        val tag = root["tag_name"]?.jsonPrimitive?.content ?: return null
        val version = tag.removePrefix("v").removePrefix("V")
        if (!SemVer.isNewer(version, currentVersion)) return null

        val notes = root["body"]?.jsonPrimitive?.content.orEmpty()
        val htmlUrl = root["html_url"]?.jsonPrimitive?.content.orEmpty()
        val assets = root["assets"]?.jsonArray ?: return null

        var targetName: String? = null
        var targetUrl: String? = null
        var shaUrl: String? = null

        for (el in assets) {
            val obj = el.jsonObject
            val name = obj["name"]?.jsonPrimitive?.content ?: continue
            val url = obj["browser_download_url"]?.jsonPrimitive?.content ?: continue
            if (assetPredicate(name) && targetUrl == null) {
                targetName = name
                targetUrl = url
            } else if (name.endsWith(".sha256", ignoreCase = true) || name.equals("SHA256SUMS.txt", ignoreCase = true)) {
                shaUrl = url
            }
        }

        if (targetName == null || targetUrl == null) return null
        return UpdateInfo(
            tagName = tag,
            version = version,
            notes = notes,
            htmlUrl = htmlUrl,
            assetName = targetName,
            downloadUrl = targetUrl,
            sha256Url = shaUrl,
        )
    }
}
