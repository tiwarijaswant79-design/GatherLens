package com.gatherlens.app.util

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale

fun parseIsoMillis(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()
}

fun nowIso(): String = java.time.Instant.now().toString()

fun formatDate(millis: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))

fun formatDateTime(millis: Long): String =
    SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(millis))

fun formatTime(millis: Long): String =
    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))

fun formatRelative(millis: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - millis).coerceAtLeast(0)
    val minutes = diff / 60_000
    val hours = diff / 3_600_000
    val days = diff / 86_400_000
    return when {
        diff < 45_000 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> formatDate(millis)
    }
}

fun formatDateRange(startAt: Long, endAt: Long?): String {
    if (endAt == null || endAt <= startAt || formatDate(startAt) == formatDate(endAt)) return formatDate(startAt)
    return "${formatDate(startAt)} â€“ ${formatDate(endAt)}"
}

fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
}

data class InvitePayload(
    val token: String,
    val supabaseUrl: String? = null,
    val supabaseAnonKey: String? = null
) {
    val hasBackend: Boolean get() = !supabaseUrl.isNullOrBlank() && !supabaseAnonKey.isNullOrBlank()
}

private fun decodeQueryValue(value: String): String =
    runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value).trim()

private fun encodeQueryValue(value: String): String =
    URLEncoder.encode(value.trim(), StandardCharsets.UTF_8.name())

fun buildInviteUri(token: String, supabaseUrl: String? = null, supabaseAnonKey: String? = null): String {
    val base = "gatherlens://join?invite=${encodeQueryValue(token)}"
    val url = supabaseUrl?.trim()?.trimEnd('/').orEmpty()
    val anon = supabaseAnonKey?.trim().orEmpty()
    return if (url.isNotEmpty() && anon.isNotEmpty()) {
        "$base&url=${encodeQueryValue(url)}&anon=${encodeQueryValue(anon)}"
    } else {
        base
    }
}

fun parseInviteQr(raw: String): InvitePayload {
    val text = raw.trim()
    if (text.isEmpty()) return InvitePayload("")
    val query = text.substringBefore("#").substringAfter("?", missingDelimiterValue = "")
    if (query.isNotEmpty() && query.contains("=")) {
        val params = query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf("=")
            if (idx <= 0) null
            else pair.substring(0, idx).lowercase() to decodeQueryValue(pair.substring(idx + 1))
        }.toMap()
        val token = params["invite"] ?: params["token"] ?: ""
        val url = (params["url"] ?: params["supabase_url"])?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val anon = (params["anon"] ?: params["anon_key"] ?: params["key"])?.takeIf { it.isNotBlank() }
        if (token.isNotBlank()) return InvitePayload(token, url, anon)
    }
    return InvitePayload(joinTokenFromQr(text))
}

fun joinTokenFromQr(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty()) return ""
    val lower = text.lowercase()
    for (marker in listOf("invite=", "token=")) {
        val markerIndex = lower.indexOf(marker)
        if (markerIndex >= 0) {
            return decodeQueryValue(text.substring(markerIndex + marker.length).substringBefore("&").substringBefore("#"))
        }
    }
    if (lower.startsWith("gatherlens://") || lower.startsWith("blink://")) {
        return text.substringAfterLast("/").trim()
    }
    return text
}
