package com.roylet.photos

import com.roylet.photos.immich.toDetails
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.compose.LocalAsyncImagePreviewHandler
import com.roylet.photos.data.ServerConfig
import com.roylet.photos.ui.AppNav
import com.roylet.photos.ui.Routes
import com.roylet.photos.ui.Tabs
import com.roylet.photos.ui.components.BrutalTabBar
import com.roylet.photos.ui.components.LocalReducedMotion
import com.roylet.photos.ui.gallery.GridDensity
import com.roylet.photos.ui.gallery.GridSelection
import com.roylet.photos.ui.gallery.TimelineGrid
import com.roylet.photos.ui.components.ScreenHeader
import com.roylet.photos.ui.gallery.PhotosScreen
import com.roylet.photos.ui.theme.Brutal
import com.roylet.photos.ui.theme.BrutalDark
import com.roylet.photos.ui.theme.Palette
import com.roylet.photos.ui.theme.PhotosTheme
import com.roylet.photos.ui.viewer.VideoFrameCache
import com.roylet.photos.ui.viewer.ViewerScreen
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Timeline grid and viewer with a fake library (see [FakeGallery]):
 *   ./gradlew testDebugUnitTest -Pscreenshots --tests '*GalleryScreenshotTest*'
 * Output: app/build/screenshots/gallery-*.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h880dp-xhdpi")
class GalleryScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PhotosApp>()
    private val outDir = File(System.getProperty("screenshotDir") ?: "build/screenshots")

    @Before fun only() = assumeTrue(System.getProperty("screenshots") == "true")

    @After fun signOut() = app.container.settings.signOut()

    private fun shoot(name: String, dark: Boolean = false, before: () -> Unit = {}, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            // Reduced motion: Coil's crossfade runs on wall-clock time, which the paused test clock can't advance.
            CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides FakeGallery.previewHandler, LocalReducedMotion provides true) {
                PhotosTheme(dark = dark) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        before()
        // Let the state written by injected input reach composition (the clock is paused).
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1500)
        val view = compose.activity.window.decorView.rootView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        outDir.mkdirs()
        File(outDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun timelinePhone() {
        app.container.settings.saveServer(ServerConfig(publicUrl = "https://photos.example.com", apiKey = "k", userId = "u-1", email = "me@example.com"))
        FakeGallery.install(app.container)
        shoot("gallery-01-timeline") { AppNav(app.container) }
    }

    @Test fun timelineSelecting() = selecting("gallery-02-selecting", dark = false)

    /** The selection bar, check rings and cell tint in the dark theme. */
    @Test fun timelineSelectingDark() = selecting("gallery-02-selecting-dark", dark = true)

    /** A narrow phone with a three-digit count: the bar keeps "128 selected" and moves more into ⋯. */
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun timelineSelectingNarrow() = selecting("gallery-02-selecting-narrow", dark = false, count = 128)

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun timelineSelectingNarrowDark() = selecting("gallery-02-selecting-narrow-dark", dark = true, count = 128)

    private fun selecting(name: String, dark: Boolean, count: Int = 6) {
        val repo = FakeGallery.repository(loadAll = true)
        val first = FakeGallery.assetsOf(FakeGallery.buckets[0].key)
        val all = FakeGallery.buckets.flatMap { FakeGallery.assetsOf(it.key) }
        val ids = if (count == 6) first.take(5).map { it.id }.toSet() + first[8].id else all.take(count).map { it.id }.toSet()
        val selection = GridSelection().apply { set(ids) }
        shoot(name, dark = dark) {
            Column(Modifier.fillMaxSize().background(Palette.paper)) {
                PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {}, selection = selection, modifier = Modifier.weight(1f))
                BrutalTabBar(Tabs, Routes.TIMELINE, {})
            }
        }
    }

    /** New album from the Albums tab: the timeline in pick mode with three photos chosen. */
    @Test fun albumPicker() = albumPicker("gallery-12-album-picker", dark = false)

    @Test fun albumPickerDark() = albumPicker("gallery-12-album-picker-dark", dark = true)

    private fun albumPicker(name: String, dark: Boolean) {
        val repo = FakeGallery.repository(loadAll = true)
        val first = FakeGallery.assetsOf(FakeGallery.buckets[0].key)
        val selection = GridSelection(picking = true).apply { set(setOf(first[0].id, first[2].id, first[6].id)) }
        shoot(name, dark = dark) {
            com.roylet.photos.ui.albums.AlbumPhotoPicker("Beach day", repo, onAdd = {}, onSkip = {}, onBack = {}, selection = selection)
        }
    }

    /** The compact month overview (pinched all the way out). */
    @Test fun timelineMonths() = months("gallery-07-months", dark = false)

    @Test fun timelineMonthsDark() = months("gallery-07-months-dark", dark = true)

    private fun months(name: String, dark: Boolean) {
        val repo = FakeGallery.repository(loadAll = true)
        shoot(name, dark = dark) {
            Column(Modifier.fillMaxSize().background(Palette.paper)) {
                ScreenHeader("Photos")
                TimelineGrid(repo, onOpen = { _, _ -> }, initialDensity = GridDensity.Months, modifier = Modifier.weight(1f))
            }
        }
    }

    /** Pinched in to two per row: portrait pairs fill the width, sharp preview renditions. */
    @Test fun timelineTwoUp() = closeUp("gallery-08-two-up", GridDensity.Duo)

    /** Pinched all the way in: the one-up feed, tall portraits capped and centred. */
    @Test fun timelineOneUp() = closeUp("gallery-09-one-up", GridDensity.Feed)

    /** The feed scrolled to a 9:16 portrait: capped at 70% of the viewport and centred. */
    @Test fun timelineOneUpPortrait() = closeUp("gallery-11-one-up-portrait", GridDensity.Feed) { s ->
        (0 until s.total).first { s.assetAt(it)?.let { a -> a.ratio < 0.6f } == true }
    }

    @Test @Config(qualifiers = "w900dp-h600dp-xhdpi")
    fun timelineTwoUpTablet() = closeUp("gallery-10-two-up-tablet", GridDensity.Duo)

    private fun closeUp(name: String, density: GridDensity, reveal: ((com.roylet.photos.domain.timeline.TimelineSnapshot) -> Int)? = null) {
        val repo = FakeGallery.repository(loadAll = true)
        val revealIndex = reveal?.invoke(repo.snapshot.value)
        shoot(name) {
            Column(Modifier.fillMaxSize().background(Brutal.Paper)) {
                ScreenHeader("Photos")
                TimelineGrid(repo, onOpen = { _, _ -> }, initialDensity = density, revealIndex = revealIndex, modifier = Modifier.weight(1f))
            }
        }
    }

    @Test @Config(qualifiers = "w900dp-h600dp-xhdpi")
    fun timelineTablet() {
        app.container.settings.saveServer(ServerConfig(publicUrl = "https://photos.example.com", apiKey = "k", userId = "u-1", email = "me@example.com"))
        FakeGallery.install(app.container)
        shoot("gallery-03-timeline-tablet") { AppNav(app.container) }
    }

    @Test fun viewer() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = landscapeIndex(repo)
        shoot("gallery-04-viewer", dark = true) {
            ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}, modifier = Modifier.background(BrutalDark.Canvas))
        }
    }

    @Test fun viewerInfo() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = landscapeIndex(repo)
        shoot("gallery-05-viewer-info", dark = true) {
            ViewerScreen(
                repo, startIndex = index, onBack = {}, onEdit = {}, initialInfo = true,
                loadDetails = { id -> FakeGallery.details(repo.snapshot.value.assetAt(repo.snapshot.value.indexOf(id))!!).toDetails() },
            )
        }
    }

    /** A video opens full-bleed: no bars, no filmstrip, no controls. */
    @Test fun viewerVideo() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = videoIndex(repo)
        shoot("gallery-06-viewer-video", dark = true) { ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}) }
    }

    /** One tap on the video: the chrome and the control card come back. */
    @Test fun viewerVideoControls() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = videoIndex(repo)
        val id = repo.snapshot.value.assetAt(index)!!.id
        shoot("gallery-06-viewer-video-controls", dark = true, before = { tapVideo(id) }) {
            ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {})
        }
    }

    private fun tapVideo(id: String) {
        compose.onNodeWithTag("viewer-video-$id").performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
    }

    private fun videoIndex(repo: com.roylet.photos.domain.timeline.TimelineRepository): Int {
        val s = repo.snapshot.value
        return (0 until s.total).first { s.assetAt(it)?.let { a -> a.isVideo && (a.durationMs ?: 0) > 60_000 && a.ratio > 1.2f } == true }
    }

    /** Mid-scrub on a video: preview bubble, frame strip and the bar under the finger. */
    @Test fun viewerVideoScrubbing() {
        val repo = FakeGallery.repository(loadAll = true)
        val s = repo.snapshot.value
        val index = (0 until s.total).first { s.assetAt(it)?.let { a -> a.isVideo && (a.durationMs ?: 0) > 60_000 && a.ratio > 1.2f } == true }
        val asset = s.assetAt(index)!!
        val strip = VideoFrameCache.obtain(asset.id, asset.durationMs!!)!!
        FakeGallery.videoFrames(asset, strip.count).forEachIndexed { i, b -> strip.frames[i] = b.asImageBitmap() }
        shoot("gallery-08-viewer-video-scrub", dark = true, before = {
            tapVideo(asset.id)
            compose.onNodeWithTag("video-seekbar", useUnmergedTree = true).performTouchInput {
                down(Offset(width * 0.15f, centerY))
                moveTo(Offset(width * 0.45f, centerY))
                moveTo(Offset(width * 0.62f, centerY))
            }
        }) { ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}) }
        VideoFrameCache.clear()
    }

    /** Phone landscape (compact height): the photo full-bleed, one row of actions over a top scrim. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun viewerLandscape() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = landscapeIndex(repo)
        shoot("gallery-13-viewer-landscape", dark = true) {
            ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}, modifier = Modifier.background(BrutalDark.Canvas))
        }
    }

    /** Phone landscape, a video with the chrome: top row, the slim control bar over a bottom scrim. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun viewerLandscapeVideoControls() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = videoIndex(repo)
        val id = repo.snapshot.value.assetAt(index)!!.id
        shoot("gallery-14-viewer-landscape-video-controls", dark = true, before = { tapVideo(id) }) {
            ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {})
        }
    }

    /** Phone landscape, a video as it opens: nothing but the video. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun viewerLandscapeVideo() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = videoIndex(repo)
        shoot("gallery-15-viewer-landscape-video", dark = true) { ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}) }
    }

    /** Phone landscape: the ⋯ sheet. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun viewerLandscapeMore() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = landscapeIndex(repo)
        shoot("gallery-16-viewer-landscape-more", dark = true, before = {
            compose.onNodeWithContentDescription("More").performClick()
        }) {
            ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}, modifier = Modifier.background(BrutalDark.Canvas))
        }
    }

    /** Phone landscape, mid-scrub: the preview bubble above the slim bar. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun viewerLandscapeVideoScrubbing() {
        val repo = FakeGallery.repository(loadAll = true)
        val index = videoIndex(repo)
        val asset = repo.snapshot.value.assetAt(index)!!
        val strip = VideoFrameCache.obtain(asset.id, asset.durationMs!!)!!
        FakeGallery.videoFrames(asset, strip.count).forEachIndexed { i, b -> strip.frames[i] = b.asImageBitmap() }
        shoot("gallery-17-viewer-landscape-video-scrub", dark = true, before = {
            tapVideo(asset.id)
            compose.onNodeWithTag("video-seekbar", useUnmergedTree = true).performTouchInput {
                down(Offset(width * 0.15f, centerY))
                moveTo(Offset(width * 0.45f, centerY))
                moveTo(Offset(width * 0.62f, centerY))
            }
        }) { ViewerScreen(repo, startIndex = index, onBack = {}, onEdit = {}) }
        VideoFrameCache.clear()
    }

    private fun landscapeIndex(repo: com.roylet.photos.domain.timeline.TimelineRepository): Int {
        val s = repo.snapshot.value
        return (3 until s.total).first { s.assetAt(it)?.let { a -> a.isImage && a.ratio in 1.3f..1.6f && a.isLivePhoto.not() } == true }
    }

}
