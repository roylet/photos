package com.roylet.photos.ui.viewer

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.IntSize
import androidx.compose.material.icons.rounded.Refresh
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.size.Precision
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.roylet.photos.domain.timeline.TimelineAsset
import com.roylet.photos.domain.timeline.TimelineRepository
import com.roylet.photos.domain.library.AssetDetails
import com.roylet.photos.domain.source.Capabilities
import com.roylet.photos.domain.source.Capability
import com.roylet.photos.ui.sources.assetCapabilities
import com.roylet.photos.ui.components.BrutalSpinner
import com.roylet.photos.ui.cast.CastButton
import com.roylet.photos.ui.cast.CastingBanner
import com.roylet.photos.ui.cast.LocalCastController
import com.roylet.photos.ui.cast.rememberCastState
import com.roylet.photos.ui.cast.MoreAction
import com.roylet.photos.ui.cast.SlideshowSheet
import com.roylet.photos.ui.cast.CastSignInHost
import com.roylet.photos.ui.cast.ViewerMoreSheet
import com.roylet.photos.download.DownloadAvailability
import com.roylet.photos.download.Downloads
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import com.roylet.photos.ui.cast.stopCastingAction
import com.roylet.photos.cast.RemotePlayback
import com.roylet.photos.cast.SlideshowRunner
import com.roylet.photos.cast.SlideshowState
import com.roylet.photos.cast.TimelineQueue
import com.roylet.photos.ui.components.KeepScreenOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Slideshow
import com.roylet.photos.ui.components.DarkButton
import com.roylet.photos.ui.components.DarkIconButton
import com.roylet.photos.ui.cast.CastRoutePicker
import androidx.compose.material.icons.rounded.Cast
import com.roylet.photos.ui.components.brutalDark
import com.roylet.photos.ui.components.reducedMotion
import com.roylet.photos.ui.gallery.AssetActions
import com.roylet.photos.ui.gallery.AssetImage
import com.roylet.photos.domain.source.AssetRef
import com.roylet.photos.ui.gallery.LocalAssetActions
import com.roylet.photos.ui.gallery.LocalMediaUrls
import com.roylet.photos.ui.gallery.MediaUrls
import com.roylet.photos.ui.gallery.ThumbHashCache
import com.roylet.photos.ui.gallery.sharedAsset
import com.roylet.photos.ui.gallery.thumbHashBackground
import com.roylet.photos.ui.theme.BrutalDark
import com.roylet.photos.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import kotlin.math.abs

/**
 * Full-screen viewer over a timeline: swipe between every asset of [timeline] (months load on
 * demand), pinch / double-tap zoom, drag down to dismiss, tap to toggle the chrome.
 *
 * Chrome (top bar, filmstrip, action bar, video controls): photos open with it, videos without
 * (full-bleed playback; a tap brings it back and it hides again after [CHROME_AUTO_HIDE_MS] of
 * playback without a touch; paused, it stays). Paging onto a video hides it, paging from a video
 * back to a photo shows it. While casting, a video page is a remote, so it's treated as a photo.
 * With the chrome hidden the system bars hide too (swipe to peek); they come back with it.
 *
 * Compact height (below [CompactViewerHeight], e.g. a phone in landscape): the media stays
 * full-bleed and the chrome only overlays it on scrims: one top row with every action (no
 * filmstrip, no bottom bar) and a slim video control row near the bottom.
 *
 * @param startIndex global timeline index to open at; [startId] corrects it if the timeline shifted.
 * @param onIndexChange reports the current index (so the grid can scroll to it for the return transition).
 * @param loadDetails fetches the info sheet's [AssetDetails] (the active LibrarySource's `details`).
 */
@Composable
fun ViewerScreen(
    timeline: TimelineRepository,
    startIndex: Int,
    onBack: () -> Unit,
    onEdit: (assetId: String) -> Unit,
    modifier: Modifier = Modifier,
    /** Edit for videos (the video editor); defaults to [onEdit]. */
    onEditVideo: (assetId: String) -> Unit = onEdit,
    startId: String? = null,
    onIndexChange: (Int) -> Unit = {},
    loadDetails: suspend (String) -> AssetDetails? = { null },
    actions: AssetActions = LocalAssetActions.current,
    /** Chrome shown at first; null picks by the opening asset (photos yes, videos no). */
    initialChrome: Boolean? = null,
    initialInfo: Boolean = false,
) {
    val snapshot by timeline.snapshot.collectAsState()
    LaunchedEffect(timeline) { timeline.start() }
    val urls = LocalMediaUrls.current
    val reduced = reducedMotion()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    var loadedPage by remember { mutableIntStateOf(-1) }

    val pager = rememberPagerState(initialPage = startIndex.coerceAtLeast(0)) { snapshot.total }
    // If months were added/removed since the grid computed startIndex, find the asset by id.
    LaunchedEffect(snapshot.total > 0) {
        if (startId == null || snapshot.total == 0) return@LaunchedEffect
        val at = snapshot.assetAt(pager.currentPage)
        if (at == null) timeline.ensureLoadedAt(startIndex)
        if (at != null && at.id != startId) snapshot.indexOf(startId).takeIf { it >= 0 }?.let { pager.scrollToPage(it) }
    }
    val indexChanged by rememberUpdatedState(onIndexChange)
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { page ->
            timeline.ensureLoadedAt(page)
            indexChanged(page)
        }
    }
    val current = snapshot.assetAt(pager.currentPage)
    // Everything here was deleted or archived away: nothing left to show.
    val status by timeline.status.collectAsState()
    LaunchedEffect(snapshot.total == 0, status) { if (snapshot.total == 0 && status == TimelineRepository.Status.Ready) onBack() }

    // Casting: the settled page goes to the TV (swiping on the phone changes what's on the TV);
    // video pages become a remote, so the local player never plays alongside.
    val cast = LocalCastController.current
    val castState = rememberCastState()
    val casting = castState.casting

    val opening = snapshot.assetAt(startIndex)
    var chrome by rememberSaveable { mutableStateOf(initialChrome ?: !(opening?.isVideo == true && !casting)) }
    var info by rememberSaveable { mutableStateOf(initialInfo) }
    val zoomed = remember { mutableStateMapOf<Int, Boolean>() }
    var liveFor by remember { mutableStateOf<String?>(null) }
    // Shared by the video pages; only the settled page shows controls.
    val scrub = remember { ScrubController() }

    val castActions = remember(cast) {
        CastRemoteActions(
            togglePlay = { cast?.togglePlay() },
            seekTo = { cast?.seekTo(it) },
            setVolume = { cast?.setVolume(it) },
            stop = { cast?.stop() },
        )
    }
    val settledAsset = snapshot.assetAt(pager.settledPage)

    // Slideshow: on the TV while casting (the controller runs it; the pager follows), else on the
    // phone (this runner turns the pages). Swiping by hand stops either.
    var moreSheet by remember { mutableStateOf(false) }
    var slideshowSheet by remember { mutableStateOf(false) }
    var slideIntervalS by rememberSaveable { mutableIntStateOf(5) }
    var slideShuffle by rememberSaveable { mutableStateOf(false) }
    var localShow by remember { mutableStateOf<SlideshowState?>(null) }
    val localRunner = remember(timeline) {
        SlideshowRunner(scope, { i, _ -> scope.launch { if (reduced) pager.scrollToPage(i) else pager.animateScrollToPage(i) } }, { RemotePlayback() }, { localShow = it })
    }
    DisposableEffect(localRunner) { onDispose { localRunner.stop() } }
    KeepScreenOn(localShow != null)
    val tvShow = castState.slideshow
    LaunchedEffect(tvShow?.index) {
        val i = tvShow?.index ?: return@LaunchedEffect
        if (i != pager.currentPage) { if (reduced || abs(i - pager.currentPage) > 3) pager.scrollToPage(i) else pager.animateScrollToPage(i) }
    }
    LaunchedEffect(casting, settledAsset?.id) {
        val page = pager.settledPage
        localShow?.let { if (it.index != page) localRunner.stop() }
        castState.slideshow?.let { if (it.index != page) cast?.stopSlideshow() }
        if (casting && settledAsset != null) cast?.show(settledAsset)
    }
    // Leaving the viewer ends the TV's slideshow too (it walks this viewer's timeline, and outside
    // the viewer nothing could stop it short of STOP CASTING); a rotation doesn't.
    val activity = LocalActivity.current
    DisposableEffect(cast) {
        onDispose { if (activity?.isChangingConfigurations != true) cast?.stopSlideshow() }
    }
    // Casting started mid-slideshow on the phone: the phone's show stops (start one on the TV from ⋯).
    LaunchedEffect(casting) { if (casting) localRunner.stop() }

    // Chrome by kind: a (local) video page starts full-bleed, a photo after a video brings it back.
    // Keyed on the page the pager is landing on, so the bars fade as the new page comes in.
    val pageIsVideo by remember(casting) { derivedStateOf { snapshot.assetAt(pager.currentPage)?.let { it.isVideo && !casting } } }
    var lastKind by rememberSaveable { mutableStateOf(opening?.let { it.isVideo && !casting }) }
    var lastPage by rememberSaveable { mutableIntStateOf(pager.currentPage) }
    LaunchedEffect(pageIsVideo, pager.currentPage) {
        val video = pageIsVideo ?: return@LaunchedEffect
        val was = lastKind
        val moved = pager.currentPage != lastPage
        lastKind = video
        lastPage = pager.currentPage
        // The phone's slideshow keeps the chrome away (bringing it back would stop the show).
        if (localShow != null || info) return@LaunchedEffect
        when {
            was == null -> if (initialChrome == null) chrome = !video
            !moved && was == video -> Unit
            video -> chrome = false
            was -> chrome = true
        }
    }
    // Auto-hide over a playing video: any touch (or the ⋯ / info sheets) restarts the wait.
    var touches by remember { mutableIntStateOf(0) }
    var videoPlaying by remember { mutableStateOf(false) }
    LaunchedEffect(chrome, videoPlaying, pageIsVideo, touches, scrub.scrubbing, moreSheet, slideshowSheet, info) {
        if (!chrome || !videoPlaying || pageIsVideo != true || scrub.scrubbing || moreSheet || slideshowSheet || info) return@LaunchedEffect
        delay(CHROME_AUTO_HIDE_MS)
        chrome = false
    }
    var castPicker by remember { mutableStateOf(false) }

    BackHandler(enabled = info) { info = false }
    // A tap during the phone's slideshow brings the chrome back and ends it.
    LaunchedEffect(chrome) { if (chrome) localRunner.stop() }
    SystemBars(visible = chrome || info)

    BoxWithConstraints(
        modifier.fillMaxSize().pointerInput(Unit) {
            // Observed, never consumed: only restarts the chrome's auto-hide.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touches++
            }
        },
    ) {
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        // Phone landscape and other short windows: full-bleed media under one overlaid row of actions.
        val compact = isCompactViewerHeight(maxHeight)
        val dismiss = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
        val progress = (dismiss.value.y / heightPx).coerceIn(0f, 1f)
        val dismissThreshold = with(LocalDensity.current) { 1100.dp.toPx() }

        // Preload: the pager composes one page either side; the prefetcher also warms the memory
        // and disk caches with the previews of ±2 pages at their exact on-screen size, once the
        // current page has its image.
        val pageSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        val prefetcher = remember(timeline, urls, pageSize) {
            NeighbourPrefetcher(object : PrefetchTarget {
                override fun ensureLoadedAt(index: Int) = timeline.ensureLoadedAt(index)
                override fun enqueue(index: Int): PrefetchHandle? {
                    if (inspection) return null
                    // Videos too: only their poster (the preview frame), never the media.
                    val a = timeline.snapshot.value.assetAt(index) ?: return null
                    val request = previewRequest(context, urls, a.id, fitPx(a.ratio, pageSize.width, pageSize.height)).build()
                    val job = SingletonImageLoader.get(context).enqueue(request)
                    return PrefetchHandle { job.dispose() }
                }
            })
        }
        DisposableEffect(prefetcher) { onDispose { prefetcher.clear() } }
        LaunchedEffect(prefetcher, pager) {
            snapshotFlow { pager.settledPage }.collectLatest { page ->
                prefetcher.moveTo(page, timeline.snapshot.value.total)
                // Neighbours wait for the current page (bounded, so a stuck load can't block them).
                withTimeoutOrNull(1500) { snapshotFlow { loadedPage }.first { it == page } }
                // Buckets arriving later make more neighbours known: prefetch them as they come.
                timeline.snapshot.collect { prefetcher.prefetch(page, it.total) }
            }
        }

        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = (1f - progress * 1.8f).coerceIn(0f, 1f) }
                .background(BrutalDark.Canvas),
        )

        Box(
            Modifier.fillMaxSize()
                .dragToDismiss(
                    enabled = { zoomed[pager.currentPage] != true && !info && !scrub.scrubbing },
                    onDrag = { d -> scope.launch { dismiss.snapTo(dismiss.value + d) } },
                    onRelease = { v ->
                        val y = dismiss.value.y
                        if (y > heightPx * 0.16f || v.y > dismissThreshold) {
                            onBack()
                        } else scope.launch {
                            dismiss.animateTo(Offset.Zero, if (reduced) snap() else spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow))
                        }
                    },
                )
                .graphicsLayer {
                    val s = 1f - progress * 0.45f
                    translationX = dismiss.value.x * 0.6f
                    translationY = dismiss.value.y
                    scaleX = s
                    scaleY = s
                },
        ) {
            HorizontalPager(
                state = pager,
                beyondViewportPageCount = 1,
                pageSpacing = 12.dp,
                key = { snapshot.assetAt(it)?.id ?: "i$it" },
                modifier = Modifier.fillMaxSize().testTag("viewer-pager"),
            ) { page ->
                val asset = snapshot.assetAt(page)
                if (asset == null) {
                    // A failed bucket fetch isn't retried by the repository; keep asking (with backoff) until it lands.
                    LaunchedEffect(page) {
                        var attempt = 0
                        while (true) {
                            timeline.ensureLoadedAt(page)
                            delay(retryDelayMs(attempt.coerceAtMost(MAX_AUTO_RETRIES - 1))!!)
                            attempt++
                        }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BrutalSpinner(size = 32.dp) }
                } else {
                    val isCurrent = page == pager.settledPage
                    if (asset.isVideo && casting) {
                        CastVideoPage(asset, urls, castState, isCurrent, chrome, castActions, onTap = { chrome = !chrome }, compact = compact)
                        if (isCurrent) LaunchedEffect(page) { loadedPage = page }
                    } else if (asset.isVideo) {
                        VideoPage(
                            asset, urls, isCurrent, chrome, scrub, onTap = { chrome = !chrome },
                            onPlaying = { if (isCurrent) videoPlaying = it },
                            compact = compact,
                        )
                        if (isCurrent) LaunchedEffect(page) { loadedPage = page }
                    } else {
                        PhotoPage(
                            asset, urls, isCurrent,
                            onTap = { chrome = !chrome },
                            onLongPress = {
                                if (asset.isLivePhoto) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); liveFor = asset.id }
                            },
                            onZoomed = { zoomed[page] = it },
                            playingLive = liveFor == asset.id,
                            onLiveEnded = { if (liveFor == asset.id) liveFor = null },
                            onPinchClose = onBack,
                            onLoaded = { if (page == pager.settledPage) loadedPage = page },
                        )
                    }
                }
            }
        }

        val chromeAlpha = (1f - progress * 4f).coerceIn(0f, 1f)
        val enter = if (reduced) fadeIn(snap()) else fadeIn(tween(160)) + slideInVertically(tween(200)) { -it / 2 }
        val exit = if (reduced) fadeOut(snap()) else fadeOut(tween(140)) + slideOutVertically(tween(180)) { -it / 2 }
        // Only what this asset's sources can do (e.g. no archive for a photo that's only on the phone).
        val caps = assetCapabilities(current)
        val onFavorite = {
            current?.let { a ->
                val fav = !a.isFavorite
                if (fav) haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                actions.favorite(listOf(a.id), fav, timeline)
            }
            Unit
        }
        val onAddToAlbum = { current?.let { actions.addToAlbum(listOf(it.id), timeline) }; Unit }
        val onEditCurrent = { current?.let { if (it.isVideo) onEditVideo(it.id) else onEdit(it.id) }; Unit }
        val onDelete = { current?.let { actions.delete(listOf(it.id), timeline) }; Unit }
        val onShare = { current?.let { actions.share(listOf(it.id), timeline) }; Unit }
        Column(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = chromeAlpha }) {
            AnimatedVisibility(chrome && !info, enter = enter, exit = exit) {
                if (compact) {
                    CompactTopBar(
                        current, caps, onBack,
                        liveActive = liveFor != null && liveFor == current?.id, onLive = { current?.let { liveFor = it.id } },
                        casting = casting,
                        onFavorite = onFavorite, onAddToAlbum = onAddToAlbum, onShare = onShare,
                        onEdit = onEditCurrent, onDelete = onDelete, onMore = { moreSheet = true },
                    )
                } else {
                    TopBar(
                        current, onBack, liveActive = liveFor != null && liveFor == current?.id, onLive = { current?.let { liveFor = it.id } },
                        casting = casting,
                        onShare = onShare,
                        onMore = { moreSheet = true },
                    )
                }
            }
            if (casting && !info) {
                CastingBanner(
                    castState,
                    onStop = { cast?.stop() },
                    onDismissNote = { if (castState.error != null) cast?.dismissError() else cast?.dismissNotice() },
                    modifier = when {
                        compact -> Modifier.windowInsetsPadding(compactSafeArea.only(if (chrome) WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        chrome -> Modifier
                        else -> Modifier.windowInsetsPadding(WindowInsets.statusBars)
                    },
                )
            }
        }
        // Compact height: no filmstrip and no action bar (their actions are in the top row).
        if (!compact) {
            val enterB = if (reduced) fadeIn(snap()) else fadeIn(tween(160)) + slideInVertically(tween(200)) { it / 2 }
            val exitB = if (reduced) fadeOut(snap()) else fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 }
            AnimatedVisibility(chrome && !info, Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = chromeAlpha }, enter = enterB, exit = exitB) {
                Column(Modifier.fillMaxWidth()) {
                    Filmstrip(pager, timeline, urls)
                    ActionBar(
                        asset = current,
                        caps = caps,
                        onFavorite = onFavorite,
                        onAddToAlbum = onAddToAlbum,
                        onEdit = onEditCurrent,
                        onDelete = onDelete,
                    )
                }
            }
        }

        // Info sheet: scrim + panel sliding up with a little overshoot.
        AnimatedVisibility(info, enter = fadeIn(tween(if (reduced) 0 else 160)), exit = fadeOut(tween(if (reduced) 0 else 160))) {
            Box(Modifier.fillMaxSize().background(BrutalDark.Canvas.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null) { info = false })
        }
        AnimatedVisibility(
            info,
            Modifier.align(Alignment.BottomCenter),
            enter = if (reduced) fadeIn(snap()) else slideInVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) { it },
            exit = if (reduced) fadeOut(snap()) else slideOutVertically(tween(200)) { it },
        ) {
            val a = current
            if (a != null) {
                var details by remember(a.id) { mutableStateOf<AssetDetails?>(null) }
                var loading by remember(a.id) { mutableStateOf(true) }
                LaunchedEffect(a.id) { details = runCatching { loadDetails(a.id) }.getOrNull(); loading = false }
                AssetInfoPanel(a, details, loading, onClose = { info = false })
            }
        }

        val tvName = castState.target?.name
        ViewerMoreSheet(
            moreSheet,
            buildList {
                // Cast and info live here (the action bar keeps the everyday four); while casting,
                // the top bar's lit cast button and STOP below take over.
                if (castState.supported && !casting) {
                    add(MoreAction(Icons.Rounded.Cast, "Cast to TV…", "Show this on a Chromecast or TV") { moreSheet = false; castPicker = true })
                }
                add(MoreAction(Icons.Rounded.Info, "Info", "Date, camera, place and file") { moreSheet = false; info = true })
                add(
                    MoreAction(
                        Icons.Rounded.Slideshow,
                        if (tvName != null) "Slideshow on TV" else "Slideshow",
                        if (tvName != null) "On $tvName, from this photo" else "Full screen, from this photo",
                    ) { moreSheet = false; slideshowSheet = true },
                )
                // Download to device (docs/SOURCES.md §12): only with Immich; greyed for what the phone already has.
                if (Capability.DOWNLOAD_TO_DEVICE in caps) {
                    val here = Downloads.availability(current) == DownloadAvailability.AlreadyOnDevice
                    add(
                        MoreAction(
                            if (here) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            "Download to device",
                            if (here) Downloads.ALREADY_HERE else "Save a copy in this phone's gallery",
                            enabled = !here,
                            tag = "viewer-download",
                        ) { moreSheet = false; current?.let { actions.download(listOf(it.id), timeline) } },
                    )
                }
                // Archive lives here (it used to crowd the top bar, which now has share and ⋯).
                if (Capability.ARCHIVE in caps) {
                    val archived = timeline.filter.visibility == com.roylet.photos.domain.timeline.Visibility.ARCHIVE
                    add(
                        MoreAction(
                            if (archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                            if (archived) "Unarchive" else "Archive",
                            if (archived) "Back to Photos" else "Hide from Photos without deleting",
                        ) { moreSheet = false; current?.let { actions.archive(listOf(it.id), timeline) } },
                    )
                }
                if (tvName != null) add(stopCastingAction(tvName) { moreSheet = false; cast?.stop() })
            },
            onDismiss = { moreSheet = false },
        )
        SlideshowSheet(
            slideshowSheet, tvName, slideIntervalS, slideShuffle,
            onStart = { s, shuffle ->
                slideIntervalS = s
                slideShuffle = shuffle
                slideshowSheet = false
                val queue = TimelineQueue(timeline)
                if (casting) cast?.startSlideshow(queue, pager.currentPage, s * 1000L, shuffle)
                else {
                    chrome = false
                    localRunner.start(queue, pager.currentPage, s * 1000L, shuffle)
                }
            },
            onDismiss = { slideshowSheet = false },
        )
        CastRoutePicker(castPicker, onDismiss = { castPicker = false })
        // An Immich item needs a login session (API-key sign-in, or the stored one was revoked).
        CastSignInHost(castState.needsSignIn && casting, onDismiss = { cast?.dismissSignIn() }, onDone = {})
    }
}

/** Ink status/nav bars with light icons while the viewer is up; hidden (swipe to peek) when the chrome is. */
@Composable
private fun SystemBars(visible: Boolean) {
    val view = LocalView.current
    if (LocalInspectionMode.current) return
    val window = (LocalActivity.current ?: view.context as? Activity)?.window ?: return
    DisposableEffect(window) {
        val c = WindowCompat.getInsetsController(window, view)
        val light = c.isAppearanceLightStatusBars
        c.isAppearanceLightStatusBars = false
        c.isAppearanceLightNavigationBars = false
        onDispose {
            c.isAppearanceLightStatusBars = light
            c.isAppearanceLightNavigationBars = light
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(visible) {
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }
}

/** How far a photo page is zoomed in (0 = fitted, 1 = max); exposed for gesture tests. */
internal val ZoomFractionKey = SemanticsPropertyKey<Float>("ZoomFraction")
internal var SemanticsPropertyReceiver.viewerZoom by ZoomFractionKey

@Composable
private fun PhotoPage(
    asset: TimelineAsset,
    urls: MediaUrls,
    isCurrent: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onZoomed: (Boolean) -> Unit,
    playingLive: Boolean,
    onLiveEnded: () -> Unit,
    onPinchClose: () -> Unit = {},
    onLoaded: () -> Unit = {},
) {
    // The zoom is applied by hand (not by `zoomable`) so it never moves the shared-element node: with
    // the grid cell underneath registered as the same shared element, a transformed node is drawn
    // through the shared-transition overlay at its untransformed bounds and the zoom never shows.
    val zoom = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = 8f), autoApplyTransformations = false)
    val pinchClose by rememberUpdatedState(onPinchClose)
    val zoomFraction = zoom.zoomFraction ?: 0f
    val zoomedIn = zoomFraction > 0.02f
    LaunchedEffect(zoomedIn) { onZoomed(zoomedIn) }
    LaunchedEffect(isCurrent) { if (!isCurrent) zoom.resetZoom(snap()) }
    // Once zoomed in far enough, swap in the full-resolution rendition (and keep it).
    var deep by remember(asset.id) { mutableStateOf(false) }
    val farIn = zoomFraction > 0.3f
    LaunchedEffect(farIn) { if (farIn) deep = true }
    val context = LocalContext.current
    val reduced = reducedMotion()

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val px = LocalDensity.current
        val fitted = fitPx(asset.ratio, constraints.maxWidth, constraints.maxHeight)
        val w = with(px) { fitted.width.toDp() }
        val h = with(px) { fitted.height.toDp() }
        val screenW = maxWidth
        val screenH = maxHeight
        val loaded by rememberUpdatedState(onLoaded)
        // Preview load state: failures retry on their own with backoff, then on tap.
        var attempt by remember(asset.id) { mutableIntStateOf(0) }
        var autoRetries by remember(asset.id) { mutableIntStateOf(0) }
        var failed by remember(asset.id) { mutableStateOf(false) }
        // A merged item opens its phone file (instant, full resolution); if that's gone or
        // unreadable, the Immich copy takes over.
        var useRemote by remember(asset.id) { mutableStateOf(false) }
        val remoteId = asset.remoteRef?.takeIf { AssetRef.isLocal(asset.id) }?.key
        val shownId = if (useRemote && remoteId != null) remoteId else asset.id
        LaunchedEffect(failed, autoRetries) {
            if (!failed) return@LaunchedEffect
            val wait = retryDelayMs(autoRetries) ?: return@LaunchedEffect
            delay(wait)
            autoRetries++
            failed = false
            attempt++
        }
        LaunchedEffect(w, h) { zoom.setContentLocation(ZoomableContentLocation.scaledInsideAndCenterAligned(with(px) { Size(w.toPx(), h.toPx()) })) }
        Box(
            Modifier.fillMaxSize()
                // Pinching in on an unzoomed photo goes back to the grid. Observed, never consumed,
                // so telephoto still owns every pinch; see [PinchToClose].
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val pinch = PinchToClose(startedUnzoomed = (zoom.zoomFraction ?: 0f) < 0.02f)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) pinch.onZoom(event.calculateZoom())
                        } while (event.changes.any { it.pressed })
                        if (pinch.shouldClose(zoomFractionNow = zoom.zoomFraction ?: 0f)) pinchClose()
                    }
                }
                .zoomable(zoom, onClick = { onTap() }, onLongClick = { onLongPress() })
                .testTag("viewer-page-${asset.id}")
                .semantics { viewerZoom = zoom.zoomFraction ?: 0f },
            contentAlignment = Alignment.Center,
        ) {
            val hash = remember(asset.thumbhash) { ThumbHashCache.get(asset.thumbhash) }
            // Untransformed: the morph's start/end bounds.
            Box(Modifier.size(w, h).sharedAsset(asset.id, inViewer = true)) {
                // Screen-sized and centred, so telephoto's transformation (computed in the zoomable
                // node's coordinates) applies unchanged.
                Box(
                    Modifier.requiredSize(screenW, screenH).graphicsLayer {
                        val t = zoom.contentTransformation
                        if (t.isSpecified) {
                            scaleX = t.scale.scaleX
                            scaleY = t.scale.scaleY
                            rotationZ = t.rotationZ
                            translationX = t.offset.x
                            translationY = t.offset.y
                            transformOrigin = t.transformOrigin
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(w, h).testTag("viewer-photo-${asset.id}").thumbHashBackground(hash, BrutalDark.Raised)) {
                        // The floor the page never drops below: the grid's thumbnail, straight from the
                        // memory cache when the grid showed it (same plain-URL key), else from disk/network.
                        val thumb = remember(shownId) {
                            val url = urls.thumbnail(shownId)
                            ImageRequest.Builder(context).data(url).memoryCacheKey(url).placeholderMemoryCacheKey(url)
                                .size(THUMB_PX, THUMB_PX).precision(Precision.INEXACT).build()
                        }
                        AsyncImage(thumb, contentDescription = null, modifier = Modifier.fillMaxSize())
                        val preview = remember(shownId, fitted, reduced) {
                            previewRequest(context, urls, shownId, fitted).crossfade(if (reduced) 0 else 200).build()
                        }
                        // A new painter per attempt, so a retry really goes back to the network.
                        key(attempt) {
                            AsyncImage(
                                preview, contentDescription = null, modifier = Modifier.fillMaxSize(),
                                onState = { st ->
                                    when (st) {
                                        is AsyncImagePainter.State.Success -> { failed = false; loaded() }
                                        is AsyncImagePainter.State.Error ->
                                            if (remoteId != null && !useRemote) useRemote = true else { failed = true; loaded() }
                                        else -> {}
                                    }
                                },
                            )
                        }
                        if (deep) {
                            val full = remember(shownId) {
                                ImageRequest.Builder(context).data(urls.fullsize(shownId))
                                    .placeholderMemoryCacheKey(urls.preview(shownId))
                                    .size(4096, 4096)
                                    .crossfade(if (reduced) 0 else 200)
                                    .build()
                            }
                            AsyncImage(full, contentDescription = null, modifier = Modifier.fillMaxSize())
                        }
                        if (playingLive && asset.livePhotoVideoId != null) {
                            LivePhotoMotion(urls.video(asset.livePhotoVideoId), onLiveEnded)
                        }
                    }
                }
            }
            if (failed) {
                LoadError(
                    asset.id,
                    retrying = retryDelayMs(autoRetries) != null,
                    onRetry = { autoRetries = 0; failed = false; attempt++ },
                )
            }
        }
    }
}

/** Decode size for the thumbnail floor under a photo; about what the grid loads. */
private const val THUMB_PX = 320

/** Shown over the thumbnail when the preview couldn't load. Tapping retries now. */
@Composable
private fun LoadError(id: String, retrying: Boolean, onRetry: () -> Unit) {
    Row(
        Modifier.testTag("viewer-load-error-$id")
            .brutalDark(BrutalDark.Panel, shape = RoundedCornerShape(50), shadow = 3.dp)
            .clickable(onClick = onRetry)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Refresh, null, tint = BrutalDark.Text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (retrying) "Couldn't load · retrying" else "Couldn't load · tap to retry", style = Type.Label, color = BrutalDark.Text)
    }
}

/** Plays a live photo's motion once over the still, then fades back. */
@Composable
private fun LivePhotoMotion(url: String, onEnded: () -> Unit) {
    val player = rememberPlayer(url, autoPlay = true) ?: return
    val ended by rememberUpdatedState(onEnded)
    DisposableEffect(player) {
        val l = object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED) ended() }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    VideoSurface(player, Modifier.fillMaxSize())
}

@Composable
private fun VideoPage(
    asset: TimelineAsset,
    urls: MediaUrls,
    isCurrent: Boolean,
    chrome: Boolean,
    scrub: ScrubController,
    onTap: () -> Unit,
    onPlaying: (Boolean) -> Unit = {},
    compact: Boolean = false,
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = onTap).testTag("viewer-video-${asset.id}"),
        contentAlignment = Alignment.Center,
    ) {
        val px = LocalDensity.current
        val fitted = fitPx(asset.ratio, constraints.maxWidth, constraints.maxHeight)
        val w = with(px) { fitted.width.toDp() }
        val h = with(px) { fitted.height.toDp() }
        val url = urls.video(asset.id)
        // Where (and whether) it was playing, so a rotation (activity recreation) carries on from there.
        // Cleared on leaving the page: coming back to a video starts it afresh, as before.
        val resume = rememberSaveable(asset.id, saver = ResumePoint.Saver) { ResumePoint() }
        LaunchedEffect(isCurrent) { if (!isCurrent) resume.reset() }
        val player = if (isCurrent) rememberPlayer(url, autoPlay = resume.playing, startAtMs = resume.atMs) else null
        val playback = rememberPlaybackState(player, asset.durationMs ?: 0)
        if (player != null) {
            LaunchedEffect(player) {
                snapshotFlow { playback.position to playback.playing }.collect { (at, _) ->
                    resume.atMs = at
                    resume.playing = player.playWhenReady
                }
            }
        }
        // Frames for the scrub strip: only for the settled page, and only once it plays or the bar is touched.
        var wantFrames by remember(asset.id) { mutableStateOf(false) }
        LaunchedEffect(playback.playing) { if (playback.playing) wantFrames = true }
        val playing by rememberUpdatedState(onPlaying)
        LaunchedEffect(isCurrent, playback.playing) { if (isCurrent) playing(playback.playing) }
        val frames = rememberVideoFrames(asset.id, url, playback.duration, active = isCurrent && wantFrames)
        Box(Modifier.size(w, h).sharedAsset(asset.id, inViewer = true)) {
            AssetImage(urls.preview(asset.id), asset.thumbhash, fitted.width, fitted.height, Modifier.fillMaxSize())
            if (player != null) VideoSurface(player, Modifier.fillMaxSize())
        }
        if (player == null && !scrub.scrubbing) {
            Box(Modifier.brutalDark(BrutalDark.Orange, shape = RoundedCornerShape(50), shadow = 4.dp).size(64.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, "Play", tint = BrutalDark.Shadow, modifier = Modifier.size(34.dp))
            }
        }
        val reduced = reducedMotion()
        if (compact) {
            // A slim bar over a bottom scrim, clear of the gesture areas; the video never moves.
            AnimatedVisibility(
                chrome && isCurrent, Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(if (reduced) snap() else tween(160)), exit = fadeOut(if (reduced) snap() else tween(140)),
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    BottomScrim()
                    VideoControls(
                        player, playback,
                        Modifier.windowInsetsPadding(compactGestureSafeArea).padding(start = 12.dp, end = 12.dp, bottom = 10.dp).fillMaxWidth(),
                        frames = frames,
                        aspect = asset.ratio,
                        scrub = scrub,
                        onBarTouched = { wantFrames = true },
                        compact = true,
                    )
                }
            }
        } else AnimatedVisibility(
            chrome && isCurrent, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(if (reduced) snap() else tween(160)), exit = fadeOut(if (reduced) snap() else tween(140)),
        ) {
            VideoControls(
                player, playback,
                Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, end = 12.dp, bottom = 150.dp).fillMaxWidth(),
                frames = frames,
                aspect = asset.ratio,
                scrub = scrub,
                onBarTouched = { wantFrames = true },
            )
        }
    }
}

@Composable
private fun TopBar(
    asset: TimelineAsset?,
    onBack: () -> Unit,
    liveActive: Boolean,
    onLive: () -> Unit,
    casting: Boolean = false,
    onShare: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().background(BrutalDark.Canvas)
            .drawBehind { drawLine(BrutalDark.Raised, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx()) }
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DarkIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
        Spacer(Modifier.width(12.dp))
        if (asset != null) {
            Column(Modifier.weight(1f)) {
                Text(takenDate(asset, "d MMMM yyyy"), style = Type.Title, color = BrutalDark.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(takenDate(asset, "EEE HH:mm"), asset.city ?: asset.country).joinToString(" · ")
                Text(sub, style = Type.Small, color = BrutalDark.MutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (asset.isLivePhoto) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.brutalDark(if (liveActive) BrutalDark.Orange else BrutalDark.Panel, shape = RoundedCornerShape(50), shadow = 3.dp)
                        .clickable(onClick = onLive).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (liveActive) BrutalDark.Shadow else BrutalDark.Text
                    Icon(Icons.Rounded.MotionPhotosOn, null, tint = ink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("LIVE", style = Type.Label, color = ink)
                }
            }
        } else Spacer(Modifier.weight(1f))
        // Lit only while casting: tap for the TV's controls (volume, stop). Starting a cast is in ⋯.
        if (casting) {
            Spacer(Modifier.width(8.dp))
            CastButton(dark = true)
        }
        if (onShare != null) {
            Spacer(Modifier.width(8.dp))
            DarkIconButton(Icons.Rounded.Share, "Share", onShare, enabled = asset != null)
        }
        if (onMore != null) {
            Spacer(Modifier.width(8.dp))
            DarkIconButton(Icons.Rounded.MoreVert, "More", onMore)
        }
    }
}

/**
 * Compact height (phone landscape): one row over the top of the media on a fading scrim, holding
 * everything the portrait top bar and action bar do: back, the date on one line, then ♡, album,
 * share, EDIT, delete and ⋯ (and the lit cast button while casting). Smaller (40dp) buttons.
 */
@Composable
private fun CompactTopBar(
    asset: TimelineAsset?,
    caps: Capabilities,
    onBack: () -> Unit,
    liveActive: Boolean,
    onLive: () -> Unit,
    casting: Boolean,
    onFavorite: () -> Unit,
    onAddToAlbum: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMore: () -> Unit,
) {
    val button = CompactButton
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to ScrimColor.copy(alpha = 0.82f), 0.6f to ScrimColor.copy(alpha = 0.5f), 1f to Color.Transparent))
            .windowInsetsPadding(compactSafeArea.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 28.dp)
            .testTag("viewer-compact-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DarkIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, size = button)
        Spacer(Modifier.width(12.dp))
        if (asset != null) {
            val sub = listOfNotNull(takenDate(asset, "EEE HH:mm"), asset.city ?: asset.country).joinToString(" · ")
            Text(
                buildAnnotatedString {
                    append(takenDate(asset, "d MMMM yyyy"))
                    withStyle(SpanStyle(color = BrutalDark.MutedText, fontSize = Type.Small.fontSize, fontWeight = FontWeight.Medium, fontFamily = Type.Small.fontFamily)) {
                        append("   ")
                        append(sub)
                    }
                },
                style = Type.Title.copy(fontSize = 16.sp),
                color = BrutalDark.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (asset.isLivePhoto) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.brutalDark(if (liveActive) BrutalDark.Orange else BrutalDark.Panel, shape = RoundedCornerShape(50), shadow = 3.dp)
                        .clickable(onClick = onLive).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (liveActive) BrutalDark.Shadow else BrutalDark.Text
                    Icon(Icons.Rounded.MotionPhotosOn, null, tint = ink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("LIVE", style = Type.Label, color = ink)
                }
            }
        } else Spacer(Modifier.weight(1f))
        Spacer(Modifier.width(4.dp))
        val enabled = asset != null
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            // Lit only while casting, as in the portrait top bar.
            if (casting) CastButton(dark = true, size = button)
            if (Capability.FAVORITE in caps) FavoriteButton(asset?.isFavorite == true, onFavorite, enabled = enabled, side = button)
            if (Capability.SERVER_ALBUMS in caps) DarkIconButton(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to album", onAddToAlbum, enabled = enabled, size = button)
            DarkIconButton(Icons.Rounded.Share, "Share", onShare, enabled = enabled, size = button)
            if (Capability.EDIT_SAVE in caps) DarkButton("Edit", onEdit, icon = Icons.Rounded.Edit, enabled = enabled, height = button)
            if (Capability.TRASH in caps) DarkIconButton(Icons.Rounded.DeleteOutline, "Delete", onDelete, enabled = enabled, size = button)
            DarkIconButton(Icons.Rounded.MoreVert, "More", onMore, size = button)
        }
    }
}

@Composable
private fun ActionBar(
    asset: TimelineAsset?,
    caps: Capabilities,
    onFavorite: () -> Unit,
    onAddToAlbum: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    // Two groups at the bar's ends: keep (♡, album) on the left, change (EDIT, delete) on the right.
    Row(
        Modifier.fillMaxWidth().background(BrutalDark.Canvas)
            .drawBehind { drawLine(BrutalDark.Raised, Offset.Zero, Offset(size.width, 0f), 2.dp.toPx()) }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("viewer-actions"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val gap = Arrangement.spacedBy(10.dp)
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            if (Capability.FAVORITE in caps) FavoriteButton(asset?.isFavorite == true, onFavorite, enabled = asset != null)
            if (Capability.SERVER_ALBUMS in caps) DarkIconButton(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to album", onAddToAlbum, enabled = asset != null)
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            if (Capability.EDIT_SAVE in caps) DarkButton("Edit", onEdit, icon = Icons.Rounded.Edit, enabled = asset != null)
            if (Capability.TRASH in caps) DarkIconButton(Icons.Rounded.DeleteOutline, "Delete", onDelete, enabled = asset != null)
        }
    }
}

/** Heart that pops (overshoot scale + a burst ring) when turned on. */
@Composable
private fun FavoriteButton(favorite: Boolean, onClick: () -> Unit, enabled: Boolean, side: Dp = 44.dp) {
    val reduced = reducedMotion()
    val pop = remember { Animatable(1f) }
    val ring = remember { Animatable(1f) }
    var last by remember { mutableStateOf(favorite) }
    LaunchedEffect(favorite) {
        if (favorite != last && favorite && !reduced) {
            launch { pop.snapTo(0.55f); pop.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = 700f)) }
            launch { ring.snapTo(0f); ring.animateTo(1f, tween(420)) }
        }
        last = favorite
    }
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(side).drawBehind {
                val t = ring.value
                if (t < 1f) drawCircle(BrutalDark.Orange.copy(alpha = 1f - t), radius = size.minDimension * (0.4f + 0.6f * t), style = Stroke(3.dp.toPx() * (1f - t) + 1f))
            },
        )
        Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
            DarkIconButton(
                if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (favorite) "Unfavourite" else "Favourite",
                onClick, active = favorite, enabled = enabled, size = side,
            )
        }
    }
}

/** Thumbnail strip under the photo, kept centred on the pager's page; tap to jump. */
@Composable
private fun Filmstrip(pager: PagerState, timeline: TimelineRepository, urls: MediaUrls) {
    val snapshot by timeline.snapshot.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = pager.currentPage)
    val scope = rememberCoroutineScope()
    val px = LocalDensity.current
    val cell = 40.dp
    val reduced = reducedMotion()
    BoxWithConstraints(Modifier.fillMaxWidth().background(BrutalDark.Canvas).padding(vertical = 8.dp).testTag("viewer-filmstrip")) {
        val side = (maxWidth - cell) / 2
        val target by remember { derivedStateOf { pager.currentPage } }
        LaunchedEffect(target) {
            if (reduced || abs(list.firstVisibleItemIndex - target) > 40) list.scrollToItem(target) else list.animateScrollToItem(target)
        }
        LazyRow(
            state = list,
            contentPadding = PaddingValues(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            items(count = snapshot.total, key = { snapshot.assetAt(it)?.id ?: "f$it" }) { i ->
                val a = snapshot.assetAt(i)
                val selected = i == pager.currentPage
                val wantW = if (selected && a != null) (52.dp * a.ratio.coerceIn(0.6f, 1.6f)) else cell
                val width by animateFloatAsState(wantW.value, if (reduced) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "film")
                val shape = RoundedCornerShape(4.dp)
                Box(
                    Modifier.width(width.dp).height(if (selected) 52.dp else 44.dp)
                        .border(2.dp, if (selected) BrutalDark.Orange else BrutalDark.Raised, shape)
                        .padding(2.dp)
                        .clickable { scope.launch { if (reduced) pager.scrollToPage(i) else pager.animateScrollToPage(i) } },
                ) {
                    if (a == null) {
                        LaunchedEffect(i) { timeline.ensureLoadedAt(i) }
                        Box(Modifier.fillMaxSize().background(BrutalDark.Raised))
                    } else {
                        AssetImage(urls.thumbnail(a.id), a.thumbhash, with(px) { 52.dp.roundToPx() }, with(px) { 52.dp.roundToPx() }, Modifier.fillMaxSize(), placeholderColor = BrutalDark.Raised)
                    }
                }
            }
        }
    }
}

/** Below this window height (phone landscape) the viewer goes full-bleed with one overlaid row of chrome. */
internal val CompactViewerHeight = 480.dp

internal fun isCompactViewerHeight(height: Dp): Boolean = height < CompactViewerHeight

/** The compact chrome's button size (the portrait bars use 44dp). */
internal val CompactButton = 40.dp

/** What the compact chrome's scrims fade from. */
internal val ScrimColor = BrutalDark.Canvas

/**
 * Where the compact chrome keeps clear of: the system bars (even while hidden, so nothing jumps
 * when they come and go) and the display cutout.
 */
@OptIn(ExperimentalLayoutApi::class)
internal val compactSafeArea: WindowInsets
    @Composable get() = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)

/** Compact-height bottom controls keep clear of these: [compactSafeArea] plus the gesture areas (back swipes at the sides, home at the bottom). */
internal val compactGestureSafeArea: WindowInsets
    @Composable get() = compactSafeArea.union(WindowInsets.systemGestures).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

/** The compact chrome's bottom scrim, under the slim controls only: clear at the top, dark at the bottom edge. */
@Composable
internal fun BoxScope.BottomScrim() {
    val inset = compactGestureSafeArea.asPaddingValues().calculateBottomPadding()
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp + inset)
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to ScrimColor.copy(alpha = 0.45f), 1f to ScrimColor.copy(alpha = 0.85f))),
    )
}

/** A video page's place, saved across activity recreation (rotation). Plain fields: written while playing without recomposing. */
internal class ResumePoint(var atMs: Long = 0L, var playing: Boolean = true) {
    fun reset() { atMs = 0L; playing = true }

    companion object {
        val Saver = listSaver<ResumePoint, Any>(save = { listOf(it.atMs, it.playing) }, restore = { ResumePoint(it[0] as Long, it[1] as Boolean) })
    }
}

/** How long a playing video's chrome stays up without a touch. */
internal const val CHROME_AUTO_HIDE_MS = 3_000L
