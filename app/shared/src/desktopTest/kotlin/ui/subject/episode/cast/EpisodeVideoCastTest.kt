/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode.cast

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow
import me.him188.ani.app.data.models.preference.DarkMode
import me.him188.ani.app.domain.cast.CastDevice
import me.him188.ani.app.domain.cast.CastMediaOptions
import me.him188.ani.app.domain.cast.CastMediampPlayer
import me.him188.ani.app.domain.cast.DlnaService
import me.him188.ani.app.domain.media.cache.engine.MediaCacheEngineKey
import me.him188.ani.app.domain.media.player.ChunkState
import me.him188.ani.app.domain.media.player.staticMediaCacheProgressState
import me.him188.ani.app.domain.player.VideoLoadingState
import me.him188.ani.app.platform.ContextMP
import me.him188.ani.app.platform.GrantedPermissionManager
import me.him188.ani.app.platform.PermissionManager
import me.him188.ani.app.ui.episode.share.MediaShareData
import me.him188.ani.app.ui.foundation.ProvideCompositionLocalsForPreview
import me.him188.ani.app.ui.framework.boundsInNormalAndUnboundedDialogLayers
import me.him188.ani.app.ui.framework.doesNotExist
import me.him188.ani.app.ui.framework.exists
import me.him188.ani.app.ui.framework.hasPaneTitle
import me.him188.ani.app.ui.framework.runAniComposeUiTest
import me.him188.ani.app.ui.subject.episode.EpisodeVideoDefaults
import me.him188.ani.app.ui.subject.episode.EpisodeVideoImpl
import me.him188.ani.app.ui.subject.episode.TAG_SHOW_CAST
import me.him188.ani.app.ui.subject.episode.video.components.EpisodeVideoSideSheets
import me.him188.ani.app.ui.subject.episode.video.components.SideSheets
import me.him188.ani.app.videoplayer.ui.ControllerVisibility
import me.him188.ani.app.videoplayer.ui.MutablePlayerFullscreenState
import me.him188.ani.app.videoplayer.ui.NoOpPlaybackSpeedController
import me.him188.ani.app.videoplayer.ui.NoOpVideoAspectRatio
import me.him188.ani.app.videoplayer.ui.PlaybackSpeedControllerState
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.ui.VideoAspectRatioControllerState
import me.him188.ani.app.videoplayer.ui.gesture.GestureFamily
import me.him188.ani.app.videoplayer.ui.gesture.NoOpLevelController
import me.him188.ani.app.videoplayer.ui.progress.PlayerControllerDefaults
import me.him188.ani.app.videoplayer.ui.progress.PlayerProgressSliderState
import me.him188.ani.app.videoplayer.ui.progress.TAG_SPEED_SWITCHER_TEXT_BUTTON
import org.openani.mediamp.InternalForInheritanceMediampApi
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.test.TestMediampPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 播放器上的投屏入口, 选择设备的界面, 以及投屏期间的状态显示.
 */
class EpisodeVideoCastTest {
    @OptIn(InternalForInheritanceMediampApi::class)
    private class FakeCastPlayer(
        override val device: CastDevice,
        backend: TestMediampPlayer,
    ) : CastMediampPlayer, MediampPlayer by backend {
        override var mediaOptions: CastMediaOptions = CastMediaOptions()
        override val isRelaying = MutableStateFlow(false)
        override val hasDanmaku = MutableStateFlow(false)
        override val volume = MutableStateFlow<Int?>(null)
        val volumeRequests = ArrayList<Int>()
        override fun setVolume(volume: Int) {
            volumeRequests += volume
        }
    }

    private val tv = CastDevice(
        id = "uuid:tv",
        name = "Living room TV",
        model = "Acme TV 55",
        host = "192.168.1.50",
        avTransport = DlnaService("urn:schemas-upnp-org:service:AVTransport:1", "http://192.168.1.50/avt"),
        renderingControl = null,
    )
    private val box = tv.copy(id = "uuid:box", name = "Bedroom box", model = null, host = "192.168.1.60")

    private val controllerState = PlayerControllerState(ControllerVisibility.Visible)
    private val castingDevice = MutableStateFlow<CastDevice?>(null)
    private val discoveredDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    private val castPlayer = MutableStateFlow<CastMediampPlayer?>(null)
    private val alwaysRelay = MutableStateFlow(false)
    private val danmaku = MutableStateFlow(false)
    private val danmakuSupported = MutableStateFlow(true)

    /** 每次投屏或退出投屏的请求. */
    private val castRequests = ArrayList<CastDevice?>()
    private var permissionGranted = true
    private var permissionRequestCount = 0
    private var openSettingsCount = 0

    /** 像 iOS 那样由系统自己询问权限, 不告诉应用结果. */
    private var permissionOpaque = false
    private val permissionManager = object : PermissionManager by GrantedPermissionManager {
        override val isLocalNetworkPermissionOpaque: Boolean get() = permissionOpaque
        override fun checkLocalNetworkPermission(context: ContextMP): Boolean = permissionGranted
        override suspend fun requestLocalNetworkPermission(context: ContextMP): Boolean {
            permissionRequestCount++
            return permissionGranted
        }

        override fun openSystemAppSettings(context: ContextMP) {
            openSettingsCount++
        }
    }
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
    }

    private val castState = EpisodeCastState(
        device = castingDevice,
        discoveredDevices = discoveredDevices,
        castPlayer = castPlayer,
        alwaysRelay = alwaysRelay,
        danmaku = danmaku,
        danmakuSupported = danmakuSupported,
        onCast = {
            castRequests += it
            castingDevice.value = it
        },
        onSetAlwaysRelay = { alwaysRelay.value = it },
        onSetDanmaku = { danmaku.value = it },
        permissionManager = permissionManager,
    )

    private val progressSliderState = PlayerProgressSliderState(
        { 0L },
        { 100_000 },
        { persistentListOf() },
        onPreview = {},
        onPreviewFinished = {},
    )

    private val SemanticsNodeInteractionsProvider.castButton
        get() = onNodeWithTag(TAG_SHOW_CAST, useUnmergedTree = true)
    private val SemanticsNodeInteractionsProvider.castSheet
        get() = onNodeWithTag(TAG_CAST_SHEET, useUnmergedTree = true)
    private val SemanticsNodeInteractionsProvider.castStatus
        get() = onNodeWithTag(TAG_CAST_STATUS, useUnmergedTree = true)
    private val SemanticsNodeInteractionsProvider.speedSwitcher
        get() = onNodeWithTag(TAG_SPEED_SWITCHER_TEXT_BUTTON, useUnmergedTree = true)

    @Composable
    private fun Player(castState: EpisodeCastState? = this.castState) {
        ProvideCompositionLocalsForPreview(darkMode = DarkMode.DARK) {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                PlayerContent(castState)
            }
        }
    }

    @Composable
    private fun PlayerContent(castState: EpisodeCastState?) {
        val scope = rememberCoroutineScope()
        val playerState = remember { TestMediampPlayer(scope.coroutineContext) }
        val expanded = true
        val fullscreenState = remember { MutablePlayerFullscreenState(expanded) }
        val cacheProgressInfoFlow = staticMediaCacheProgressState(ChunkState.NONE).flow
        EpisodeVideoImpl(
            playerState = playerState,
            castState = castState,
            expanded = expanded,
            hasNextEpisode = true,
            onClickNextEpisode = {},
            playerControllerState = controllerState,
            title = { Text("Title") },
            danmakuHost = {},
            danmakuEnabled = false,
            onToggleDanmaku = {},
            videoLoadingStateFlow = remember {
                MutableStateFlow(VideoLoadingState.Succeed(MediaCacheEngineKey.Anitorrent))
            },
            fullscreenState = fullscreenState,
            danmakuEditor = {},
            onClickScreenshot = {},
            detachedProgressSlider = {
                PlayerControllerDefaults.MediaProgressSlider(
                    progressSliderState,
                    cacheProgressInfoFlow = cacheProgressInfoFlow,
                    enabled = false,
                )
            },
            sidebarVisible = true,
            onToggleSidebar = {},
            progressSliderState = progressSliderState,
            cacheProgressInfoFlow = cacheProgressInfoFlow,
            audioController = NoOpLevelController,
            brightnessController = NoOpLevelController,
            playbackSpeedControllerState = remember {
                PlaybackSpeedControllerState(NoOpPlaybackSpeedController, scope = scope)
            },
            videoAspectRatioControllerState = remember {
                VideoAspectRatioControllerState(NoOpVideoAspectRatio, scope)
            },
            leftBottomTips = {},
            fullscreenSwitchButton = {},
            sideSheets = { sheetsController ->
                EpisodeVideoDefaults.SideSheets(
                    sheetsController,
                    controllerState,
                    playerSettingsPage = {},
                    editDanmakuRegexFilterPage = {},
                    mediaSelectorPage = {},
                    episodeSelectorPage = {},
                    castPage = {
                        if (castState != null) {
                            EpisodeVideoSideSheets.CastSheet(
                                castState,
                                expanded = expanded,
                                onDismissRequest = { goBack() },
                            )
                        }
                    },
                )
            },
            shareData = MediaShareData(null, null),
            onClickCache = {},
            gestureFamily = GestureFamily.MOUSE,
        )
    }

    private fun startCasting(device: CastDevice = tv): FakeCastPlayer {
        val player = FakeCastPlayer(device, TestMediampPlayer())
        castingDevice.value = device
        castPlayer.value = player
        return player
    }

    /**
     * 不是全屏时设备列表是底部弹窗. iOS 的弹窗图层有时用无限高度测量 sheet (#3724),
     * sheet 里 `fillMaxHeight(0.6f)` 不限制无限的高度, 设备列表 (verticalScroll) 不能因此闪退, sheet 仍在原来的位置.
     */
    @Test
    fun `phone cast sheet measures in an unbounded dialog layer`() {
        discoveredDevices.value = listOf(tv, box)
        val (normal, unbounded) = boundsInNormalAndUnboundedDialogLayers(hasPaneTitle()) {
            ProvideCompositionLocalsForPreview(darkMode = DarkMode.DARK) {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    EpisodeVideoSideSheets.CastSheet(castState, expanded = false, onDismissRequest = {})
                }
            }
        }
        assertTrue(normal.top >= 0.dp && normal.top < 768.dp, "normal=$normal")
        assertEquals(normal, unbounded)
    }

    @Test
    fun `cast entry is hidden when casting is unsupported`() = runAniComposeUiTest {
        setContent { Player(castState = null) }
        waitForIdle()

        assertTrue(castButton.doesNotExist())
        assertTrue(castStatus.doesNotExist())
        // 用来确认控制栏已经显示, 上面的断言不是因为整个顶栏都没出来
        assertTrue(speedSwitcher.exists())
    }

    @Test
    fun `cast button opens the device list and searches while it is open`() = runAniComposeUiTest {
        setContent { Player() }
        waitForIdle()
        assertTrue(castSheet.doesNotExist())
        assertEquals(0, discoveredDevices.subscriptionCount.value)

        castButton.performClick()
        waitUntil { castSheet.exists() }
        waitUntil { discoveredDevices.subscriptionCount.value == 1 }
        // 还没有找到设备
        onAllNodesWithTag(TAG_CAST_DEVICE_ITEM, useUnmergedTree = true).assertCountEquals(0)

        discoveredDevices.value = listOf(tv, box)
        waitUntil { onNodeWithText("Living room TV").exists() }
        onAllNodesWithTag(TAG_CAST_DEVICE_ITEM, useUnmergedTree = true).assertCountEquals(2)
        assertTrue(onNodeWithText("Acme TV 55").exists())
        // 没有型号的设备显示地址, 用来区分同名设备
        assertTrue(onNodeWithText("192.168.1.60").exists())
        assertEquals(1, permissionRequestCount)
    }

    @Test
    fun `choosing a device starts casting and closes the list`() = runAniComposeUiTest {
        discoveredDevices.value = listOf(tv, box)
        setContent { Player() }
        castButton.performClick()
        waitUntil { onNodeWithText("Bedroom box").exists() }

        onNodeWithText("Bedroom box").performClick()

        waitUntil { castSheet.doesNotExist() }
        assertEquals(listOf<CastDevice?>(box), castRequests)
        // 关闭后停止搜索
        waitUntil { discoveredDevices.subscriptionCount.value == 0 }
        waitUntil { castStatus.exists() }
        assertTrue(onNodeWithText("Bedroom box", substring = true).exists())
    }

    @Test
    fun `casting shows the status and hides controls of the local picture`() = runAniComposeUiTest {
        setContent { Player() }
        waitForIdle()
        assertTrue(castStatus.doesNotExist())
        assertTrue(speedSwitcher.exists())

        runOnIdle { startCasting() }

        waitUntil { castStatus.exists() }
        assertTrue(onNodeWithText("Living room TV", substring = true).exists())
        // DLNA 不支持倍速, 截图截到的也只是本机的黑屏
        waitUntil { speedSwitcher.doesNotExist() }

        runOnIdle {
            castingDevice.value = null
            castPlayer.value = null
        }
        waitUntil { castStatus.doesNotExist() }
        waitUntil { speedSwitcher.exists() }
    }

    @Test
    fun `status tells when this device is relaying the video`() = runAniComposeUiTest {
        setContent { Player() }
        val player = runOnIdle { startCasting() }
        waitUntil { castStatus.exists() }
        val hint = "This device is relaying the video"
        assertTrue(onNodeWithText(hint, substring = true).doesNotExist())

        runOnIdle { player.isRelaying.value = true }

        waitUntil { onNodeWithText(hint, substring = true).exists() }
    }

    @Test
    fun `status tells when this device is drawing the danmaku into the video`() = runAniComposeUiTest {
        setContent { Player() }
        val player = runOnIdle { startCasting() }
        waitUntil { castStatus.exists() }
        val hint = "This device is drawing the danmaku into the video"
        assertTrue(onNodeWithText(hint, substring = true).doesNotExist())

        runOnIdle {
            player.isRelaying.value = true
            player.hasDanmaku.value = true
        }

        waitUntil { onNodeWithText(hint, substring = true).exists() }
        // 转码也是由本机提供视频, 但只显示更具体的那一条提示
        assertTrue(onNodeWithText("This device is relaying the video", substring = true).doesNotExist())
    }

    @Test
    fun `status can stop casting`() = runAniComposeUiTest {
        setContent { Player() }
        runOnIdle { startCasting() }
        waitUntil { castStatus.exists() }

        onNodeWithTag(TAG_CAST_STATUS_STOP, useUnmergedTree = true).performClick()

        waitUntil { castStatus.doesNotExist() }
        assertEquals(listOf<CastDevice?>(null), castRequests)
    }

    @Test
    fun `status can switch to another device`() = runAniComposeUiTest {
        discoveredDevices.value = listOf(tv, box)
        setContent { Player() }
        runOnIdle { startCasting(tv) }
        waitUntil { castStatus.exists() }

        onNodeWithTag(TAG_CAST_STATUS_SWITCH_DEVICE, useUnmergedTree = true).performClick()
        waitUntil { castSheet.exists() }
        // 正在投屏的设备标为已连接
        waitUntil { onNodeWithText("Connected").exists() }
        onNodeWithText("Bedroom box").performClick()

        waitUntil { castSheet.doesNotExist() }
        assertEquals(listOf<CastDevice?>(box), castRequests)
    }

    @Test
    fun `the casting device is listed even when the search does not find it`() = runAniComposeUiTest {
        discoveredDevices.value = listOf(box)
        setContent { Player() }
        runOnIdle { startCasting(tv) }
        castButton.performClick()

        waitUntil { castSheet.exists() }
        waitUntil { onNodeWithText("Bedroom box").exists() }
        onAllNodesWithTag(TAG_CAST_DEVICE_ITEM, useUnmergedTree = true).assertCountEquals(2)
        assertTrue(onNodeWithTag(TAG_CAST_STOP, useUnmergedTree = true).exists())
    }

    @Test
    fun `device list stops casting`() = runAniComposeUiTest {
        setContent { Player() }
        runOnIdle { startCasting() }
        castButton.performClick()
        waitUntil { onNodeWithTag(TAG_CAST_STOP, useUnmergedTree = true).exists() }

        onNodeWithTag(TAG_CAST_STOP, useUnmergedTree = true).performClick()

        waitUntil { castSheet.doesNotExist() }
        assertEquals(listOf<CastDevice?>(null), castRequests)
    }

    @Test
    fun `stop button is only offered while casting`() = runAniComposeUiTest {
        discoveredDevices.value = listOf(tv)
        setContent { Player() }
        castButton.performClick()
        waitUntil { onNodeWithText("Living room TV").exists() }

        assertTrue(onNodeWithTag(TAG_CAST_STOP, useUnmergedTree = true).doesNotExist())
        assertTrue(onNodeWithTag(TAG_CAST_VOLUME, useUnmergedTree = true).doesNotExist())
    }

    @Test
    fun `volume is shown once the device reports it`() = runAniComposeUiTest {
        setContent { Player() }
        val player = runOnIdle { startCasting() }
        castButton.performClick()
        waitUntil { castSheet.exists() }
        assertTrue(onNodeWithTag(TAG_CAST_VOLUME, useUnmergedTree = true).doesNotExist())

        runOnIdle { player.volume.value = 30 }

        waitUntil { onNodeWithTag(TAG_CAST_VOLUME, useUnmergedTree = true).exists() }
    }

    @Test
    fun `relay switch updates the setting`() = runAniComposeUiTest {
        setContent { Player() }
        castButton.performClick()
        waitUntil { castSheet.exists() }

        onNodeWithTag(TAG_CAST_ALWAYS_RELAY, useUnmergedTree = true).performClick()
        waitUntil { alwaysRelay.value }

        onNodeWithTag(TAG_CAST_ALWAYS_RELAY, useUnmergedTree = true).performClick()
        waitUntil { !alwaysRelay.value }
    }

    @Test
    fun `danmaku switch updates the setting`() = runAniComposeUiTest {
        setContent { Player() }
        castButton.performClick()
        waitUntil { castSheet.exists() }
        waitUntil { onNodeWithTag(TAG_CAST_DANMAKU, useUnmergedTree = true).exists() }
        // 电视上可以有弹幕, 只说明没有外挂字幕
        assertTrue(onNodeWithText("External subtitles are not shown on the TV.").exists())

        onNodeWithTag(TAG_CAST_DANMAKU, useUnmergedTree = true).performClick()
        waitUntil { danmaku.value }

        onNodeWithTag(TAG_CAST_DANMAKU, useUnmergedTree = true).performClick()
        waitUntil { !danmaku.value }
    }

    @Test
    fun `danmaku switch is not offered when this device cannot draw them`() = runAniComposeUiTest {
        danmakuSupported.value = false
        setContent { Player() }
        castButton.performClick()
        waitUntil { castSheet.exists() }
        waitUntil { onNodeWithTag(TAG_CAST_ALWAYS_RELAY, useUnmergedTree = true).exists() }

        assertTrue(onNodeWithTag(TAG_CAST_DANMAKU, useUnmergedTree = true).doesNotExist())
        assertTrue(onNodeWithText("Danmaku and external subtitles are not shown on the TV.").exists())
    }

    @Test
    fun `devices are not searched until local network access is granted`() = runAniComposeUiTest {
        permissionGranted = false
        discoveredDevices.value = listOf(tv)
        setContent { Player() }
        castButton.performClick()

        waitUntil { onNodeWithTag(TAG_CAST_GRANT_PERMISSION, useUnmergedTree = true).exists() }
        assertEquals(1, permissionRequestCount)
        assertEquals(0, discoveredDevices.subscriptionCount.value)
        onAllNodesWithTag(TAG_CAST_DEVICE_ITEM, useUnmergedTree = true).assertCountEquals(0)

        // 拒绝过之后系统不一定再弹出询问, 所以引导到系统设置
        onNodeWithTag(TAG_CAST_GRANT_PERMISSION, useUnmergedTree = true).performClick()
        waitUntil { openSettingsCount == 1 }
        assertEquals(1, permissionRequestCount)

        // 用户在系统设置里授权后回到应用
        runOnIdle {
            lifecycleOwner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            permissionGranted = true
            lifecycleOwner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        waitUntil { onNodeWithText("Living room TV").exists() }
        assertTrue(onNodeWithTag(TAG_CAST_GRANT_PERMISSION, useUnmergedTree = true).doesNotExist())
        assertEquals(1, permissionRequestCount)
    }

    @Test
    fun `settings are offered when the system hides whether local network access was allowed`() = runAniComposeUiTest {
        permissionOpaque = true
        setContent { Player() }
        castButton.performClick()
        waitUntil { castSheet.exists() }

        // 系统说有权限, 所以照常搜索; 搜了一会儿仍然没有设备时给出去系统设置检查的途径
        mainClock.advanceTimeBy((CAST_PERMISSION_HINT_DELAY + 1.seconds).inWholeMilliseconds)
        waitUntil { onNodeWithTag(TAG_CAST_CHECK_PERMISSION, useUnmergedTree = true).exists() }
        assertEquals(1, discoveredDevices.subscriptionCount.value)
        onNodeWithTag(TAG_CAST_CHECK_PERMISSION, useUnmergedTree = true).performClick()
        waitUntil { openSettingsCount == 1 }

        runOnIdle { discoveredDevices.value = listOf(tv) }

        waitUntil { onNodeWithText("Living room TV").exists() }
        assertTrue(onNodeWithTag(TAG_CAST_CHECK_PERMISSION, useUnmergedTree = true).doesNotExist())
    }

    @Test
    fun `settings are not offered when the system reports local network access`() = runAniComposeUiTest {
        setContent { Player() }
        castButton.performClick()
        waitUntil { castSheet.exists() }
        mainClock.advanceTimeBy((CAST_PERMISSION_HINT_DELAY + 1.seconds).inWholeMilliseconds)
        waitForIdle()

        assertTrue(onNodeWithTag(TAG_CAST_CHECK_PERMISSION, useUnmergedTree = true).doesNotExist())
    }
}
