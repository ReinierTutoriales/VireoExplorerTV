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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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

internal data class MediaDuplicateGroup(val size: Long, val files: List<MediaFile>) {
    // The oldest copy is kept; ties keep the first indexed one.
    val keep: MediaFile get() = files.minWith(compareBy<MediaFile> { it.modifiedSeconds }.thenBy { it.uri.toString() })
    val copies: List<MediaFile> get() = files.filter { it != keep }
}

internal fun mediaReadPermissions(sdk: Int): Array<String> = when {
    sdk >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
    sdk >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

internal fun hasMediaAccess(context: Context): Boolean =
    (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) ||
        mediaReadPermissions(Build.VERSION.SDK_INT).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

// Candidates share an exact size; only groups that still have two or more members are returned.
internal fun <K, T> groupsOfTwoOrMore(items: List<T>, key: (T) -> K): List<List<T>> =
    items.groupBy(key).values.filter { it.size > 1 }

private fun collections(): List<Uri> = listOf(
    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
)

@Suppress("DEPRECATION") // DATA is the only folder column before API 29.
private fun queryMedia(context: Context): List<MediaFile> {
    val folderColumn = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val projection = arrayOf(
        MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED, folderColumn
    )
    val result = ArrayList<MediaFile>()
    for (collection in collections()) {
        context.contentResolver.query(collection, projection, "${MediaStore.MediaColumns.SIZE} > 0", null, null)?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val folder = c.getColumnIndexOrThrow(folderColumn)
            while (c.moveToNext()) {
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

private suspend fun sha256(context: Context, uri: Uri, onBytes: (Long) -> Unit): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(256 * 1024)
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                onBytes(n.toLong())
            }
            bytesToHex(digest.digest())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

internal data class MediaScanProgress(val doneBytes: Long, val totalBytes: Long)

internal suspend fun findMediaDuplicates(context: Context, progress: (MediaScanProgress) -> Unit): List<MediaDuplicateGroup> =
    withContext(Dispatchers.IO) {
        val bySize = groupsOfTwoOrMore(queryMedia(context)) { it.size }
        val total = bySize.sumOf { group -> group.sumOf { it.size } }
        var done = 0L
        val groups = ArrayList<MediaDuplicateGroup>()
        for (sameSize in bySize) {
            val hashed = sameSize.mapNotNull { file ->
                sha256(context, file.uri) { done += it; progress(MediaScanProgress(done, total)) }?.let { it to file }
            }
            for (match in groupsOfTwoOrMore(hashed) { it.first }) {
                groups.add(MediaDuplicateGroup(sameSize.first().size, match.map { it.second }))
            }
        }
        groups.sortedByDescending { it.size * (it.files.size - 1) }
    }

@Composable
internal fun MediaDuplicates(onClose: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasMediaAccess(context)) }
    var revision by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<MediaDuplicateGroup>?>(null) }
    var progress by remember { mutableStateOf(MediaScanProgress(0L, 0L)) }
    var selected by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    BackHandler(enabled = !deleting, onBack = onClose)

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasMediaAccess(context)
        if (granted) revision++
    }
    val failedMessage = stringResource(R.string.media_duplicates_failed)
    fun finishDeletion(deletedBytes: Long?) {
        deleting = false
        notice = if (deletedBytes == null) failedMessage
        else resources.getString(R.string.media_duplicates_deleted, Formatter.formatFileSize(context, deletedBytes))
        groups = null
        revision++
    }
    var pendingBytes by remember { mutableLongStateOf(0L) }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) finishDeletion(pendingBytes) else deleting = false
    }

    LaunchedEffect(granted, revision) {
        if (!granted) return@LaunchedEffect
        groups = null
        progress = MediaScanProgress(0L, 0L)
        try {
            val found = findMediaDuplicates(context) { value -> progress = value }
            groups = found
            selected = found.flatMap { group -> group.copies.map { it.uri } }.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            groups = emptyList()
            notice = failedMessage
        }
        primaryFocus.requestFocus()
    }
    LaunchedEffect(Unit) { primaryFocus.requestFocus() }

    val current = groups
    val targets = current.orEmpty().flatMap { it.files }.filter { it.uri in selected }
    val targetBytes = targets.sumOf { it.size }

    if (confirm && targets.isNotEmpty()) {
        TvConfirmDialog(
            title = stringResource(R.string.media_duplicates_title),
            message = stringResource(R.string.media_duplicates_confirm, targets.size, Formatter.formatFileSize(context, targetBytes)),
            confirmLabel = stringResource(R.string.media_duplicates_delete, targets.size),
            onConfirm = {
                deleting = true
                pendingBytes = targetBytes
                val uris = targets.map { it.uri }
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
                        deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    } catch (_: Exception) {
                        finishDeletion(null)
                    }
                } else scope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        targets.sumOf { file ->
                            val rows = runCatching { context.contentResolver.delete(file.uri, null, null) }.getOrDefault(0)
                            if (rows > 0) file.size else 0L
                        }
                    }
                    finishDeletion(deleted)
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
            Text(stringResource(R.string.media_duplicates_title), style = MaterialTheme.typography.headlineMedium, color = colors.primary)
        }
        notice?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodyLarge) }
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
            current.isEmpty() -> Text(stringResource(R.string.media_duplicates_none), style = MaterialTheme.typography.titleMedium)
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
                        stringResource(R.string.media_duplicates_summary, current.size, Formatter.formatFileSize(context, targetBytes)),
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
                                    if (group.files.any { it.uri !in next }) selected = next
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
