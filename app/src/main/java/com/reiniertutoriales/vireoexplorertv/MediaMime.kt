package com.reiniertutoriales.vireoexplorertv

import java.util.Locale

// Routing hints only; actual container and codec support is determined by Media3.
internal fun mediaMime(name: String, reported: String = ""): String {
    if (reported.startsWith("video/") || reported.startsWith("audio/") || reported.startsWith("image/")) return reported
    return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mkv", "webm", "mp4", "m4v", "mov", "avi", "ts", "m2ts", "mts", "mpg", "mpeg", "flv", "3gp", "3gpp", "3g2", "vob", "m2v", "m2t" -> "video/*"
        "mp3", "flac", "alac", "m4a", "m4b", "mka", "aac", "adts", "ogg", "oga", "opus", "wav", "ac3", "eac3", "dts", "amr", "aiff", "aif", "wv" -> "audio/*"
        "jpg", "jpeg", "png", "webp", "avif", "heif", "heic", "gif", "bmp", "tif", "tiff", "jxl" -> "image/*"
        else -> reported
    }
}

internal fun inferFileMime(name: String): String =
    when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts", "mts", "m2t" -> "video/mp2t"
        "mpg", "mpeg", "vob", "m2v" -> "video/mpeg"
        "flv" -> "video/x-flv"
        "3gp", "3gpp" -> "video/3gpp"
        "3g2" -> "video/3gpp2"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a", "m4b", "alac" -> "audio/mp4"
        "aac", "adts" -> "audio/aac"
        "mka" -> "audio/x-matroska"
        "ogg", "oga", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "ac3" -> "audio/ac3"
        "eac3" -> "audio/eac3"
        "amr" -> "audio/amr"
        "aiff", "aif" -> "audio/x-aiff"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "tif", "tiff" -> "image/tiff"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        "pdf" -> "application/pdf"
        "txt", "md", "log", "srt", "vtt", "ass", "ssa" -> "text/plain"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml", "ttml", "dfxp" -> "application/xml"
        else -> java.net.URLConnection.guessContentTypeFromName(name)?.takeIf { it.isNotBlank() }
            ?: "application/octet-stream"
    }

// Keep specific provider types. Some SAF providers send a generic type for every document.
internal fun externalFileMime(name: String, reported: String): String {
    val type = reported.substringBefore(';').trim().lowercase(Locale.ROOT)
    if (type.isNotEmpty() && type != "application/octet-stream" && type != "*/*") return type
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: inferFileMime(name)
}
