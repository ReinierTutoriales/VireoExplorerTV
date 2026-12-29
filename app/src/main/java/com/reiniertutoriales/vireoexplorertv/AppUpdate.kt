package com.reiniertutoriales.vireoexplorertv

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.JsonReader
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal const val UPDATE_REPO = "ReinierTutoriales/VireoExplorerTV"
private const val MAX_UPDATE_BYTES = 64L * 1024 * 1024
private const val RELEASE_DOWNLOADS = "https://github.com/$UPDATE_REPO/releases/download"
private const val UPDATE_DIR = "updates"

internal data class ReleaseAsset(val name: String, val url: String, val size: Long, val digest: String?)
/** [size] is null when only the release page answered; the download response provides it then. */
internal data class ReleaseApk(val name: String, val url: String, val size: Long?, val sha256: String)
internal data class LatestRelease(val tag: String, val apk: ReleaseApk?)

internal fun newerRelease(installed: String, tag: String): Boolean {
    fun parts(value: String): List<Int> {
        val numbers = value.removePrefix("v").split('.')
        require(numbers.size == 3)
        return numbers.map { part ->
            require(part.isNotEmpty() && part.all { it in '0'..'9' })
            part.toInt()
        }
    }
    val current = parts(installed)
    val latest = parts(tag)
    val index = current.indices.firstOrNull { current[it] != latest[it] } ?: return false
    return latest[index] > current[index]
}

internal class GitHubRateLimitException : Exception()

/**
 * Picks the signed APK that the release workflow publishes as VireoExplorerTV-<tag>.apk. Only an asset
 * served from this repository's release downloads with a GitHub SHA-256 digest is accepted.
 */
internal fun releaseApk(tag: String, assets: List<ReleaseAsset>): ReleaseApk? {
    val name = releaseApkName(tag)
    val asset = assets.firstOrNull { it.name == name } ?: return null
    if (!asset.url.startsWith("$RELEASE_DOWNLOADS/")) return null
    if (asset.size <= 0 || asset.size > MAX_UPDATE_BYTES) return null
    val sha256 = asset.digest?.removePrefix("sha256:")?.lowercase()
        ?.takeIf(::isSha256) ?: return null
    return ReleaseApk(asset.name, asset.url, asset.size, sha256)
}

private fun releaseApkName(tag: String) = "VireoExplorerTV-$tag.apk"

private fun isSha256(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

/** Tag named by the redirect of the releases/latest page, or null when it does not point to this repository. */
internal fun releaseTagFromRedirect(location: String?): String? =
    location?.removePrefix("https://github.com")?.takeIf { it.startsWith("/$UPDATE_REPO/releases/tag/") }
        ?.substringAfterLast('/')
        ?.takeIf { tag -> tag.isNotEmpty() && tag.all { it in '0'..'9' || it == '.' } }

/** Finds the APK of [tag] in the SHA256SUMS file that the release workflow publishes next to it. */
internal fun releaseApkFromChecksums(tag: String, checksums: String): ReleaseApk? {
    val name = releaseApkName(tag)
    val sha256 = checksums.lineSequence().map { it.trim().split(Regex("\\s+\\*?"), limit = 2) }
        .firstOrNull { it.size == 2 && it[1] == name }?.first()?.lowercase()?.takeIf(::isSha256) ?: return null
    return ReleaseApk(name, "$RELEASE_DOWNLOADS/$tag/$name", null, sha256)
}

/**
 * Asks the GitHub API, which allows 60 anonymous queries an hour for each public address. TVs behind a shared
 * address can find it exhausted by others; the release page has no such quota and answers the same question.
 * It is another host, so it also covers a network that cannot reach the API.
 */
internal suspend fun fetchLatestRelease(): LatestRelease = try {
    fetchReleaseFromApi()
} catch (_: GitHubRateLimitException) {
    fetchReleaseFromPage()
} catch (e: IOException) {
    currentCoroutineContext().ensureActive()
    try {
        fetchReleaseFromPage()
    } catch (page: IOException) {
        page.addSuppressed(e)
        throw page
    }
}

private suspend fun fetchReleaseFromPage(): LatestRelease = withContext(Dispatchers.IO) {
    fun <T> get(url: String, followRedirects: Boolean, read: (HttpsURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 7000
            connection.instanceFollowRedirects = followRedirects
            connection.setRequestProperty("User-Agent", "VireoExplorerTV/" + BuildConfig.VERSION_NAME)
            if (connection.responseCode == 429) throw GitHubRateLimitException()
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }
    val tag = checkNotNull(get("https://github.com/$UPDATE_REPO/releases/latest", followRedirects = false) {
        releaseTagFromRedirect(it.getHeaderField("Location"))
    }) { "Missing release tag" }
    ensureActive()
    val checksums = get("$RELEASE_DOWNLOADS/$tag/SHA256SUMS", followRedirects = true) { connection ->
        check(connection.responseCode == 200)
        val buffer = CharArray(4096)
        connection.inputStream.reader(Charsets.UTF_8).use { reader ->
            buildString {
                while (length < buffer.size) {
                    val count = reader.read(buffer, 0, buffer.size - length)
                    if (count == -1) break
                    append(buffer, 0, count)
                }
            }
        }
    }
    LatestRelease(tag, releaseApkFromChecksums(tag, checksums))
}

private suspend fun fetchReleaseFromApi(): LatestRelease = withContext(Dispatchers.IO) {
    val connection = URL("https://api.github.com/repos/$UPDATE_REPO/releases/latest").openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 7000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "VireoExplorerTV/" + BuildConfig.VERSION_NAME)
        val code = connection.responseCode
        if (code == 403 || code == 429) throw GitHubRateLimitException()
        check(code == 200)
        var tag: String? = null
        val assets = mutableListOf<ReleaseAsset>()
        JsonReader(connection.inputStream.reader(Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "tag_name" -> tag = reader.nextString()
                    "assets" -> {
                        reader.beginArray()
                        while (reader.hasNext()) assets += readAsset(reader)
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        val resolvedTag = checkNotNull(tag?.takeIf { it.isNotBlank() }) { "Missing release tag" }
        LatestRelease(resolvedTag, releaseApk(resolvedTag, assets))
    } finally {
        connection.disconnect()
    }
}

private fun readAsset(reader: JsonReader): ReleaseAsset {
    var name = ""
    var url = ""
    var size = 0L
    var digest: String? = null
    reader.beginObject()
    while (reader.hasNext()) {
        val key = reader.nextName()
        if (reader.peek() == android.util.JsonToken.NULL) { reader.skipValue(); continue }
        when (key) {
            "name" -> name = reader.nextString()
            "browser_download_url" -> url = reader.nextString()
            "size" -> size = reader.nextLong()
            "digest" -> digest = reader.nextString()
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    return ReleaseAsset(name, url, size, digest)
}

/** Removes downloaded installers; called before a new download and once the app is up to date. */
internal suspend fun clearDownloadedUpdates(context: Context) = withContext(Dispatchers.IO) {
    File(context.cacheDir, UPDATE_DIR).deleteRecursively()
}

/**
 * Downloads the release APK into the app cache, checking its size and the SHA-256 digest that GitHub
 * publishes, then checks that it is a newer build of this package before it reaches the installer.
 */
internal suspend fun downloadUpdate(context: Context, apk: ReleaseApk, onProgress: (Int) -> Unit): File =
    withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, UPDATE_DIR)
        // Closing the system dialog must not cost a second download of the same verified file.
        val ready = File(folder, apk.name)
        if (ready.isFile && (apk.size == null || ready.length() == apk.size) && sha256(ready) == apk.sha256) {
            checkUpdateArchive(context, ready)
            onProgress(100)
            return@withContext ready
        }
        folder.deleteRecursively()
        check(folder.mkdirs()) { "Could not create the update folder" }
        val target = File(folder, apk.name)
        try {
            // GitHub answers with a redirect to its HTTPS asset storage; HttpsURLConnection follows it.
            val connection = URL(apk.url).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "VireoExplorerTV/" + BuildConfig.VERSION_NAME)
                check(connection.responseCode == 200) { "Download failed" }
                val size = apk.size ?: connection.contentLengthLong
                check(size in 1..MAX_UPDATE_BYTES) { "Unexpected update size" }
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                var reported = -1
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            // Cancelled during the read: stop before reporting progress again.
                            coroutineContext.ensureActive()
                            if (count == -1) break
                            total += count
                            check(total <= size) { "Unexpected update size" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            val percent = (total * 100 / size).toInt()
                            if (percent != reported) { reported = percent; onProgress(percent) }
                        }
                    }
                }
                check(total == size) { "Incomplete download" }
                check(digest.digest().hex() == apk.sha256) { "Update checksum mismatch" }
            } finally {
                connection.disconnect()
            }
            checkUpdateArchive(context, target)
            target
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

private suspend fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().hex()
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

private fun checkUpdateArchive(context: Context, file: File) {
    val pm = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= 33) {
        pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") pm.getPackageArchiveInfo(file.path, 0)
    }
    checkNotNull(info) { "Invalid update package" }
    check(info.packageName == context.packageName) { "Update is for another app" }
    check(PackageInfoCompat.getLongVersionCode(info) > BuildConfig.VERSION_CODE) { "Update is not newer" }
}

internal sealed interface InstallResult {
    data object Succeeded : InstallResult
    data object Cancelled : InstallResult
    data class Failed(val status: Int) : InstallResult
}

/** Results reported by the system installer for the session this process committed. */
internal object UpdateInstallEvents {
    private val results = MutableStateFlow<InstallResult?>(null)
    val latest: StateFlow<InstallResult?> = results.asStateFlow()
    fun publish(result: InstallResult?) { results.value = result }
}

/**
 * Hands the verified APK to the system PackageInstaller in one session. The system shows its own
 * confirmation (and the unknown-sources prompt where needed); [UpdateInstallReceiver] relays it.
 */
internal suspend fun installUpdate(context: Context, file: File) = withContext(Dispatchers.IO) {
    UpdateInstallEvents.publish(null)
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(file.length())
        if (Build.VERSION.SDK_INT >= 26) setInstallReason(PackageManager.INSTALL_REASON_USER)
        if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
    }
    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                    }
                    session.fsync(output)
                }
            }
            val callback = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
            // The installer adds the status extras, so the PendingIntent must be mutable; it stays explicit.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, callback, flags)
            session.commit(pending.intentSender)
        }
    } catch (e: Throwable) {
        try {
            installer.abandonSession(sessionId)
        } catch (cleanup: Exception) {
            e.addSuppressed(cleanup)
        }
        throw e
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    UpdateInstallEvents.publish(InstallResult.Failed(status))
                    return
                }
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: RuntimeException) {
                    UpdateInstallEvents.publish(InstallResult.Failed(status))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> UpdateInstallEvents.publish(InstallResult.Succeeded)
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstallEvents.publish(InstallResult.Cancelled)
            else -> UpdateInstallEvents.publish(InstallResult.Failed(status))
        }
    }
}
