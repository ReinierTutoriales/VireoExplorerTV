package com.reiniertutoriales.vireoexplorertv

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

// Exact duplicates among photos, videos and music indexed by MediaStore. This works with the media
// read permissions alone, so it does not depend on all-files access, which some TV firmwares
// cannot grant from Settings. Deletion goes through MediaStore.createDeleteRequest on API 30+
// (system consent dialog) and ContentResolver.delete with WRITE_EXTERNAL_STORAGE below.

internal data class MediaFile(val uri: Uri, val name: String, val folder: String, val size: Long, val modifiedSeconds: Long)

internal data class MediaDuplicateGroup(val size: Long, val files: List<MediaFile>, val digest: String) {
    // The oldest copy is kept; ties keep the first indexed one.
    val keep: MediaFile get() = files.minWith(compareBy<MediaFile> { it.modifiedSeconds }.thenBy { it.uri.toString() })
    val copies: List<MediaFile> get() {
        val retained = keep
        return files.filter { it != retained }
    }
}

internal fun mediaReadPermissions(sdk: Int): Array<String> = when {
    sdk >= 34 -> mediaReadPermissions(33) + Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    sdk >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
    sdk >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

internal data class MediaAccess(val images: Boolean, val videos: Boolean, val audio: Boolean, val selectedOnly: Boolean) {
    val any get() = images || videos || audio || selectedOnly
    val full get() = images && videos && audio
}

internal fun mediaAccess(sdk: Int, allFiles: Boolean, granted: (String) -> Boolean): MediaAccess {
    if (sdk < 33 || allFiles) {
        val allowed = allFiles || mediaReadPermissions(sdk).all(granted)
        return MediaAccess(allowed, allowed, allowed, false)
    }
    val images = granted(Manifest.permission.READ_MEDIA_IMAGES)
    val videos = granted(Manifest.permission.READ_MEDIA_VIDEO)
    val selected = sdk >= 34 && (!images || !videos) && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    return MediaAccess(images, videos, granted(Manifest.permission.READ_MEDIA_AUDIO), selected)
}

private fun mediaAccess(context: Context): MediaAccess = mediaAccess(
    Build.VERSION.SDK_INT, Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
) { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

// Candidates share an exact size; only groups that still have two or more members are returned.
internal fun <K, T> groupsOfTwoOrMore(items: List<T>, key: (T) -> K): List<List<T>> =
    items.groupBy(key).values.filter { it.size > 1 }

private fun collections(access: MediaAccess, includeSelected: Boolean = true): List<Uri> = buildList {
    val selected = includeSelected && access.selectedOnly
    if (access.images || selected) add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    if (access.videos || selected) add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
    if (access.audio) add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
}

@Suppress("DEPRECATION") // DATA is the only folder column before API 29.
private suspend fun queryMedia(context: Context): List<MediaFile> {
    val folderColumn = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val projection = arrayOf(
        MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED, folderColumn
    )
    val result = ArrayList<MediaFile>()
    for (collection in collections(mediaAccess(context))) {
        coroutineContext.ensureActive()
        checkNotNull(context.contentResolver.query(collection, projection, "${MediaStore.MediaColumns.SIZE} > 0", null, null)).use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val folder = c.getColumnIndexOrThrow(folderColumn)
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val rawFolder = c.getString(folder).orEmpty()
                result.add(
                    MediaFile(
                        ContentUris.withAppendedId(collection, c.getLong(id)),
                        c.getString(name).orEmpty(),
                        if (Build.VERSION.SDK_INT >= 29) rawFolder else rawFolder.substringBeforeLast('/', ""),
                        c.getLong(size),
                        c.getLong(modified)
                    )
                )
            }
        }
    }
    return result.distinctBy { it.uri }
}

internal suspend fun hashMediaStream(input: java.io.InputStream, expected: Long, buffer: ByteArray, onBytes: (Long) -> Unit): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    var read = 0L
    while (true) {
        coroutineContext.ensureActive()
        val n = input.read(buffer)
        if (n < 0) break
        read += n
        if (n == 0 || read > expected) return null
        digest.update(buffer, 0, n)
        onBytes(n.toLong())
    }
    return if (read == expected && read > 0L) bytesToHex(digest.digest()) else null
}

private suspend fun sha256(context: Context, file: MediaFile, buffer: ByteArray, onBytes: (Long) -> Unit = {}): String? {
    return try {
        context.contentResolver.openInputStream(file.uri)?.use { input ->
            hashMediaStream(input, file.size, buffer, onBytes)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

internal data class MediaScanProgress(val doneBytes: Long, val totalBytes: Long)

private data class MediaScan(val groups: List<MediaDuplicateGroup>, val unreadable: Int)

private suspend fun findMediaDuplicates(context: Context, progress: (MediaScanProgress) -> Unit): MediaScan =
    withContext(Dispatchers.IO) {
        val bySize = groupsOfTwoOrMore(queryMedia(context)) { it.size }
        val total = bySize.sumOf { group -> group.sumOf { it.size } }
        var done = 0L
        val buffer = ByteArray(256 * 1024)
        var lastPercent = -1L
        var unreadable = 0
        val groups = ArrayList<MediaDuplicateGroup>()
        for (sameSize in bySize) {
            val hashed = sameSize.mapNotNull { file ->
                val hash = sha256(context, file, buffer) {
                    done += it
                    val percent = done * 100 / total
                    if (percent != lastPercent) {
                        lastPercent = percent
                        progress(MediaScanProgress(done, total))
                    }
                }
                if (hash == null) unreadable++
                hash?.let { it to file }
            }
            for (match in groupsOfTwoOrMore(hashed) { it.first }) {
                groups.add(MediaDuplicateGroup(sameSize.first().size, match.map { it.second }, match.first().first))
            }
        }
        MediaScan(groups.sortedByDescending { it.size * (it.files.size - 1) }, unreadable)
    }

// Fail closed if every copy was marked, or if either side changed after scanning.
internal suspend fun <T> verifyGroup(files: List<T>, marked: (T) -> Boolean, unchanged: suspend (T) -> Boolean) {
    val copies = files.filter(marked)
    if (copies.isEmpty()) return
    val survivor = files.firstOrNull { !marked(it) } ?: error("No retained copy")
    check(unchanged(survivor))
    for (copy in copies) check(unchanged(copy))
}

private suspend fun verifySelection(context: Context, groups: List<MediaDuplicateGroup>, selected: Set<Uri>) {
    val buffer = ByteArray(256 * 1024)
    for (group in groups) {
        verifyGroup(group.files, { it.uri in selected }) {
            sha256(context, it, buffer) == group.digest
        }
    }
}

private fun removed(context: Context, file: MediaFile): Boolean = try {
    // A missing row under partial access may simply have been deselected.
    val collection = file.uri.toString().substringBeforeLast('/')
    collections(mediaAccess(context), includeSelected = false).any { it.toString() == collection } &&
        context.contentResolver.query(
            file.uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null
        )?.use { !it.moveToFirst() } == true
} catch (_: Exception) {
    false
}

private const val MAX_DELETE = 2000

@Composable
internal fun MediaDuplicates(onClose: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(mediaAccess(context)) }
    val granted = access.any
    var revision by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<MediaDuplicateGroup>?>(null) }
    var progress by remember { mutableStateOf(MediaScanProgress(0L, 0L)) }
    var selected by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var unreadable by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    BackHandler { if (!deleting) onClose() }

    fun refreshAccess() {
        val current = mediaAccess(context)
        if (current != access || current.selectedOnly) {
            confirm = false
            groups = null
            selected = emptySet()
            unreadable = 0
            access = current
            revision++
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!deleting) refreshAccess()
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshAccess()
    }
    val failedMessage = stringResource(R.string.media_duplicates_failed)
    var pending by remember { mutableStateOf<List<MediaFile>>(emptyList()) }
    fun finishDeletion(files: List<MediaFile>, verified: List<MediaFile>?) {
        pending = emptyList()
        deleting = false
        notice = if (verified == null) failedMessage else resources.getString(
            if (verified.size == files.size) R.string.media_duplicates_deleted else R.string.media_duplicates_partial,
            Formatter.formatFileSize(context, verified.sumOf { it.size })
        )
        access = mediaAccess(context)
        groups = null
        revision++
    }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val batch = pending
        if (result.resultCode == Activity.RESULT_OK && batch.isNotEmpty()) scope.launch {
            val verified = withContext(Dispatchers.IO) {
                batch.filter { ensureActive(); removed(context, it) }
            }
            finishDeletion(batch, verified)
        } else {
            pending = emptyList()
            deleting = false
            notice = if (result.resultCode == Activity.RESULT_CANCELED) null else failedMessage
        }
    }

    LaunchedEffect(granted, revision) {
        if (!granted) return@LaunchedEffect
        groups = null
        unreadable = 0
        progress = MediaScanProgress(0L, 0L)
        try {
            val found = findMediaDuplicates(context) { value -> progress = value }
            unreadable = found.unreadable
            groups = found.groups
            selected = found.groups.asSequence().flatMap { it.copies.asSequence() }.take(MAX_DELETE).map { it.uri }.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            groups = emptyList()
            notice = failedMessage
        }
    }
    LaunchedEffect(granted, groups, deleting) {
        if (!deleting) primaryFocus.requestFocus()
    }

    val current = groups
    val targets = current.orEmpty().flatMap { it.files }.filter { it.uri in selected }
    val targetBytes = targets.sumOf { it.size }

    if (confirm && targets.isNotEmpty()) {
        TvConfirmDialog(
            title = stringResource(R.string.media_duplicates_title),
            message = pluralStringResource(R.plurals.media_duplicates_confirm, targets.size, targets.size, Formatter.formatFileSize(context, targetBytes)),
            confirmLabel = stringResource(R.string.media_duplicates_delete, targets.size),
            onConfirm = {
                val batch = targets
                val reviewed = current.orEmpty()
                val marked = selected
                deleting = true
                notice = null
                scope.launch {
                    try {
                        check(batch.size in 1..MAX_DELETE)
                        if (Build.VERSION.SDK_INT >= 30) {
                            val request = withContext(Dispatchers.IO) {
                                verifySelection(context, reviewed, marked)
                                MediaStore.createDeleteRequest(context.contentResolver, batch.map { it.uri })
                            }
                            pending = batch
                            deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } else {
                            val verified = withContext(Dispatchers.IO) {
                                verifySelection(context, reviewed, marked)
                                batch.filter { file ->
                                    ensureActive()
                                    try {
                                        context.contentResolver.delete(file.uri, null, null) == 1 && removed(context, file)
                                    } catch (_: SecurityException) {
                                        false
                                    }
                                }
                            }
                            finishDeletion(batch, verified)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        finishDeletion(batch, null)
                    }
                }
            },
            onDismiss = { confirm = false }
        )
    }

    Column(
        Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            VireoOutlinedButton(
                text = stringResource(R.string.explorer_back),
                icon = R.drawable.symbol_arrow_back,
                enabled = !deleting,
                onClick = onClose,
                modifier = if (!granted || current == null || current.isEmpty()) Modifier.focusRequester(primaryFocus) else Modifier
            )
            Text(
                stringResource(R.string.media_duplicates_title), Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium, color = colors.primary
            )
            if (granted && !access.full) {
                VireoOutlinedButton(
                    text = stringResource(R.string.media_duplicates_access),
                    enabled = !deleting,
                    onClick = { permissionLauncher.launch(mediaReadPermissions(Build.VERSION.SDK_INT)) }
                )
            }
        }
        notice?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodyLarge) }
        if (unreadable > 0) Text(stringResource(R.string.media_duplicates_unreadable, unreadable))
        if (deleting) Text(stringResource(R.string.media_duplicates_verify))
        when {
            !granted -> {
                Text(stringResource(R.string.media_duplicates_permission), style = MaterialTheme.typography.bodyLarge)
                VireoButton(
                    text = stringResource(R.string.media_duplicates_allow),
                    onClick = { permissionLauncher.launch(mediaReadPermissions(Build.VERSION.SDK_INT)) }
                )
            }
            current == null -> {
                val share = if (progress.totalBytes > 0) (progress.doneBytes * 100 / progress.totalBytes).toInt() else 0
                Text(stringResource(R.string.media_duplicates_scanning, share), style = MaterialTheme.typography.titleMedium)
                VireoProgressBar(progress = share / 100f)
            }
            current.isEmpty() -> {
                if (notice != failedMessage && unreadable == 0) {
                    Text(stringResource(R.string.media_duplicates_none), style = MaterialTheme.typography.titleMedium)
                }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    VireoButton(
                        text = stringResource(R.string.media_duplicates_delete, targets.size),
                        icon = R.drawable.symbol_delete,
                        enabled = targets.isNotEmpty() && !deleting,
                        onClick = { confirm = true },
                        modifier = Modifier.focusRequester(primaryFocus)
                    )
                    Text(
                        pluralStringResource(R.plurals.media_duplicates_summary, current.size, current.size, Formatter.formatFileSize(context, targetBytes)),
                        style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant
                    )
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (group in current) {
                        val keep = group.keep
                        items(group.files, key = { it.uri.toString() }) { file ->
                            val isKeep = file == keep
                            val isSelected = file.uri in selected
                            ListItem(
                                selected = isSelected,
                                enabled = !deleting,
                                onClick = {
                                    // Never let every copy of a group be selected: one always stays.
                                    val next = if (isSelected) selected - file.uri else selected + file.uri
                                    if (next.size > MAX_DELETE) notice = resources.getString(R.string.media_duplicates_limit)
                                    else if (group.files.any { it.uri !in next }) selected = next
                                },
                                headlineContent = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = {
                                    Text(
                                        "${file.folder} · ${Formatter.formatFileSize(context, file.size)}",
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingContent = {
                                    Text(
                                        stringResource(if (isSelected) R.string.media_duplicates_marked else if (isKeep) R.string.media_duplicates_kept else R.string.media_duplicates_kept_manual),
                                        color = if (isSelected) colors.error else colors.primary,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                leadingContent = {
                                    Icon(painterResource(if (isSelected) R.drawable.symbol_delete else R.drawable.symbol_check), contentDescription = null)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
