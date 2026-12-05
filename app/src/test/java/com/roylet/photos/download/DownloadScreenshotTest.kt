package com.roylet.photos.download

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.dp
import coil3.compose.LocalAsyncImagePreviewHandler
import com.roylet.photos.FakeGallery
import com.roylet.photos.domain.source.Capabilities
import com.roylet.photos.domain.timeline.TimelineAsset
import com.roylet.photos.ui.Routes
import com.roylet.photos.ui.Tabs
import com.roylet.photos.ui.components.BrutalSnackbarHost
import com.roylet.photos.ui.components.BrutalTabBar
import com.roylet.photos.ui.components.LocalReducedMotion
import com.roylet.photos.ui.components.SnackbarController
import com.roylet.photos.ui.download.DownloadSheets
import com.roylet.photos.ui.download.showDownloadResult
import com.roylet.photos.ui.gallery.GridSelection
import com.roylet.photos.ui.gallery.PhotosScreen
import com.roylet.photos.ui.settings.SettingsContent
import com.roylet.photos.ui.sources.LocalCapabilities
import com.roylet.photos.ui.theme.Palette
import com.roylet.photos.ui.theme.PhotosTheme
import com.roylet.photos.ui.viewer.ViewerScreen
import com.roylet.photos.net.ConnState
import com.roylet.photos.net.ScanState
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Download to device": the viewer's ⋯ sheet, the selection bar's ⋯ menu, the version question,
 * the progress sheet, the snackbar and Settings → Downloads, light and dark:
 *   ./gradlew testDebugUnitTest -Pscreenshots --tests '*DownloadScreenshotTest*'
 * Output: app/build/screenshots/download-*.png
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h880dp-xhdpi")
class DownloadScreenshotTest(private val darkTheme: Boolean) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val outDir = File(System.getProperty("screenshotDir") ?: "build/screenshots")
    /** Phone and Immich together, as with a server. */
    private val merged = Capabilities.Local union Capabilities.Immich

    @Before fun only() = assumeTrue(System.getProperty("screenshots") == "true")

    private fun shoot(name: String, before: () -> Unit = {}, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides FakeGallery.previewHandler,
                LocalReducedMotion provides true,
                LocalCapabilities provides merged,
            ) {
                PhotosTheme(dark = darkTheme) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        before()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1500)
        val root = compose.activity.window.decorView.rootView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Every window, so popups (the selection bar's ⋯ menu) are in the picture too.
        root.draw(canvas)
        // Popups (the selection bar's ⋯ menu) are windows of their own: captured and placed where they sit.
        val popups = windows().filter { it !== root }
        if (popups.isNotEmpty()) {
            val image = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
            val p = popups.first().layoutParams as android.view.WindowManager.LayoutParams
            canvas.drawBitmap(image, p.x.toFloat(), p.y.toFloat(), null)
        }
        outDir.mkdirs()
        File(outDir, "${if (darkTheme) "$name-dark" else name}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun windows(): List<View> = runCatching {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val field = global.getDeclaredField("mViews").apply { isAccessible = true }
        (field.get(instance) as List<View>).filter { it.isAttachedToWindow && it.width > 0 }
    }.getOrDefault(emptyList())

    private val repo by lazy { FakeGallery.repository(loadAll = true) }

    private fun photoIndex(pick: (TimelineAsset) -> Boolean = { it.isImage && !it.isLivePhoto && it.ratio in 1.3f..1.6f }): Int {
        val s = repo.snapshot.value
        return (3 until s.total).first { s.assetAt(it)?.let(pick) == true }
    }

    /** The viewer's ⋯ on an Immich photo: "Download to device". */
    @Test fun viewerMenu() = shoot("download-01-viewer-menu", before = {
        compose.onNodeWithContentDescription("More").performClick()
    }) { ViewerScreen(repo, startIndex = photoIndex(), onBack = {}, onEdit = {}) }

    /** Opens the bar's ⋯ and lets the menu's entry animation run to the end. */
    private fun openMenu() {
        compose.onNodeWithContentDescription("More actions").performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** A selection's ⋯ menu: Add to album, Archive and Download to device. */
    @Test fun selectionMenu() {
        val first = FakeGallery.assetsOf(FakeGallery.buckets[0].key)
        val selection = GridSelection().apply { set(first.take(5).map { it.id }.toSet() + first[8].id) }
        shoot("download-02-selection-menu", before = { openMenu() }) {
            Column(Modifier.fillMaxSize().background(Palette.paper)) {
                PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {}, selection = selection, modifier = Modifier.weight(1f))
                BrutalTabBar(Tabs, Routes.TIMELINE, {})
            }
        }
    }

    /** A selection of phone items: the menu row is greyed, "Already on this device". */
    @Test fun selectionMenuAlreadyHere() {
        val selection = GridSelection().apply { set(setOf("local:1", "local:2", "local:3")) }
        shoot("download-03-selection-already-here", before = { openMenu() }) {
            Column(Modifier.fillMaxSize().background(Palette.paper)) {
                PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {}, selection = selection, modifier = Modifier.weight(1f))
                BrutalTabBar(Tabs, Routes.TIMELINE, {})
            }
        }
    }

    @Test fun versionQuestion() = shoot("download-04-version") {
        Box(Modifier.fillMaxSize().background(Palette.paper)) {
            PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {})
            DownloadSheets(DownloadSheet.Choose(List(12) { "a$it" }, edited = 3), DownloadState.Idle, onChoose = {}, onHide = {}, onCancel = {})
        }
    }

    @Test fun progressSheet() = shoot("download-05-progress") {
        Box(Modifier.fillMaxSize().background(Palette.paper)) {
            PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {})
            DownloadSheets(
                DownloadSheet.Progress,
                DownloadState.Running(DownloadProgress(3, 12, "PXL_20260714_beach.mp4", 18_400_000, 41_000_000), "Pictures/Photos"),
                onChoose = {}, onHide = {}, onCancel = {},
            )
        }
    }

    @Test fun downloadedSnackbar() {
        val snackbar = SnackbarController()
        showDownloadResult(snackbar, DownloadResult("Downloaded 12 items to Pictures/Photos", bucketId = 7, downloaded = 12)) {}
        shoot("download-06-snackbar") {
            Box(Modifier.fillMaxSize().background(Palette.paper)) {
                Column(Modifier.fillMaxSize()) {
                    PhotosScreen(repo, onOpen = { _, _ -> }, onSettings = {}, modifier = Modifier.weight(1f))
                    BrutalTabBar(Tabs, Routes.TIMELINE, {})
                }
                BrutalSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 84.dp))
            }
        }
    }

    /** Settings → Downloads (shown here under Accounts; the stateless content without the server sections above it). */
    @Test fun settings() = shoot("download-07-settings") {
        SettingsContent(
            server = null, state = ConnState.Offline, activeUrl = "",
            scan = ScanState.Idle, onBack = {}, onMode = {}, onSavePublic = { true }, onSaveLocal = { com.roylet.photos.net.LocalUrlResult.Cleared },
            onScan = {}, onSignOut = {},
            downloadLocation = DownloadLocation.PICTURES, downloadEdited = EditedPreference.ASK,
        )
    }
}
