package com.roylet.photos.ui.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.roylet.photos.download.DownloadManager
import com.roylet.photos.download.DownloadResult
import com.roylet.photos.download.DownloadSheet
import com.roylet.photos.download.DownloadState
import com.roylet.photos.download.DownloadVersion
import com.roylet.photos.ui.components.BrutalButton
import com.roylet.photos.ui.components.BrutalProgress
import com.roylet.photos.ui.components.BrutalSheet
import com.roylet.photos.ui.components.ButtonStyle
import com.roylet.photos.ui.components.IconBadge
import com.roylet.photos.ui.components.LocalSnackbar
import com.roylet.photos.ui.components.Pressable
import com.roylet.photos.ui.components.SnackTone
import com.roylet.photos.ui.components.SnackbarController
import com.roylet.photos.ui.theme.Palette
import com.roylet.photos.ui.theme.Type
import com.roylet.photos.util.Format

/**
 * "Download to device" on screen (docs/SOURCES.md §12): the "Original or edited?" sheet, the
 * progress sheet, and the snackbar when a job ends ("Downloaded 12 items to Pictures/Photos ·
 * VIEW", which opens the folder's page). Place it above the app content, below the snackbar host.
 */
@Composable
fun DownloadHost(downloads: DownloadManager, onOpenFolder: (Long) -> Unit, snackbar: SnackbarController = LocalSnackbar.current) {
    val sheet by downloads.sheet.collectAsState()
    val state by downloads.state.collectAsState()
    val finished by downloads.finished.collectAsState()
    LaunchedEffect(finished) {
        val r = finished ?: return@LaunchedEffect
        showDownloadResult(snackbar, r, onOpenFolder)
        downloads.consumeFinished()
    }
    DownloadSheets(sheet, state, onChoose = downloads::choose, onHide = downloads::hideSheet, onCancel = downloads::cancel)
}

/** The snackbar for a finished job; VIEW opens the folder the files went to. */
fun showDownloadResult(snackbar: SnackbarController, r: DownloadResult, onOpenFolder: (Long) -> Unit) {
    val bucket = r.bucketId
    if (r.downloaded > 0 && bucket != null) {
        snackbar.show(r.message, actionLabel = "View", tone = if (r.error) SnackTone.Error else SnackTone.Info) { onOpenFolder(bucket) }
    } else {
        snackbar.show(r.message, tone = if (r.error) SnackTone.Error else SnackTone.Info)
    }
}

/** Stateless: whichever download sheet is up. */
@Composable
fun DownloadSheets(
    sheet: DownloadSheet?,
    state: DownloadState,
    onChoose: (DownloadVersion?) -> Unit,
    onHide: () -> Unit,
    onCancel: () -> Unit,
) {
    // Keep drawing the last sheet while it slides away.
    var last by remember { mutableStateOf(sheet) }
    if (sheet != null) last = sheet
    BrutalSheet(visible = sheet != null, onDismiss = { if (sheet is DownloadSheet.Choose) onChoose(null) else onHide() }) {
        when (val s = last) {
            is DownloadSheet.Choose -> DownloadChoiceContent(s, onChoose)
            DownloadSheet.Progress -> DownloadProgressContent(state, onHide, onCancel)
            null -> Unit
        }
    }
}

/** "Original or edited?", asked once for the whole batch. */
@Composable
fun DownloadChoiceContent(sheet: DownloadSheet.Choose, onChoose: (DownloadVersion?) -> Unit) {
    val n = sheet.ids.size
    Text("Download which version?", style = Type.Headline, color = Palette.ink)
    Text(
        if (n == 1) "This item was edited in Immich." else "${sheet.edited} of ${Format.plural(n, "item")} were edited in Immich. Your answer is used for all of them.",
        style = Type.Small, color = Palette.mutedInk,
    )
    Spacer(Modifier.height(14.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VersionOption(Icons.Rounded.Photo, "Original", "The file as it was uploaded, untouched.", Modifier.testTag("download-original")) { onChoose(DownloadVersion.ORIGINAL) }
        VersionOption(Icons.Rounded.AutoFixHigh, "Edited version", "With the edits made in Immich.", Modifier.testTag("download-edited")) { onChoose(DownloadVersion.EDITED) }
    }
    Spacer(Modifier.height(12.dp))
    Text("Settings → Downloads can remember this.", style = Type.Small, color = Palette.mutedInk)
}

@Composable
private fun VersionOption(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Pressable(onClick, modifier.fillMaxWidth(), fill = Palette.card, shadow = 3.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Palette.ink, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = Type.Label, color = Palette.ink)
                Text(subtitle, style = Type.Small, color = Palette.mutedInk, maxLines = 2)
            }
        }
    }
}

/** "Downloading 3 of 12": the file, its bytes, the whole batch; HIDE keeps it going in the background. */
@Composable
fun DownloadProgressContent(state: DownloadState, onHide: () -> Unit, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(Icons.Rounded.Download, fill = Palette.mint, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val title = when (state) {
                is DownloadState.Running -> if (state.progress.total == 1) "Downloading" else "Downloading ${state.progress.current} of ${state.progress.total}"
                is DownloadState.Waiting -> "Waiting to retry"
                is DownloadState.Preparing -> "Getting ready"
                DownloadState.Idle -> "Downloading"
            }
            Text(title, style = Type.Headline, color = Palette.ink, modifier = Modifier.testTag("download-title"))
            Text(
                when (state) {
                    is DownloadState.Running -> "To ${state.folder} on this phone"
                    is DownloadState.Waiting -> "${state.done} of ${state.total} done · ${state.message}"
                    is DownloadState.Preparing -> "Checking ${Format.plural(state.count, "item")} with Immich"
                    DownloadState.Idle -> "Starting"
                },
                style = Type.Small, color = Palette.mutedInk, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(16.dp))
    val running = state as? DownloadState.Running
    BrutalProgress(running?.progress?.overall ?: 0f, moving = true)
    if (running != null && running.progress.name != null) {
        val p = running.progress
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name!!, style = Type.Small, color = Palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                if (p.length > 0) "${Format.bytes(p.bytes)} of ${Format.bytes(p.length)}" else Format.bytes(p.bytes),
                style = Type.Small, color = Palette.mutedInk,
            )
        }
        Spacer(Modifier.height(6.dp))
        BrutalProgress(p.fraction, height = 8.dp, fill = Palette.mint)
    }
    Spacer(Modifier.height(10.dp))
    Text("Originals are copied as they are, with their own date and EXIF. You can close this: it carries on in the background.", style = Type.Small, color = Palette.mutedInk)
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BrutalButton("Hide", onHide, style = ButtonStyle.Outline, modifier = Modifier.weight(1f).testTag("download-hide"))
        BrutalButton("Cancel", onCancel, style = ButtonStyle.Danger, modifier = Modifier.weight(1f).testTag("download-cancel"))
    }
}
