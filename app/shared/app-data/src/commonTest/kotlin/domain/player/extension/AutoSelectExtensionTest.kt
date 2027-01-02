/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

@file:OptIn(UnsafeEpisodeSessionApi::class)

package me.him188.ani.app.domain.player.extension

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import me.him188.ani.app.data.models.episode.EpisodeInfo
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.domain.episode.CreateMediaFetchSelectBundleFlowUseCase
import me.him188.ani.app.domain.episode.EpisodeFetchSelectPlayState
import me.him188.ani.app.domain.episode.EpisodePlayerTestSuite
import me.him188.ani.app.domain.episode.GetSubjectEpisodeInfoBundleFlowUseCase
import me.him188.ani.app.domain.episode.MediaFetchSelectBundle
import me.him188.ani.app.domain.episode.UnsafeEpisodeSessionApi
import me.him188.ani.app.domain.episode.mediaFetchSessionFlow
import me.him188.ani.app.domain.episode.mediaSelectorFlow
import me.him188.ani.app.domain.media.LocalFileMedia
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.resolver.MediaResolver
import me.him188.ani.app.domain.media.resolver.TestUniversalMediaResolver
import me.him188.ani.app.domain.media.selector.MediaAutoSelectOutcome
import me.him188.ani.app.domain.media.selector.MediaSelector
import me.him188.ani.app.domain.media.selector.MediaSelectorAutoSelectUseCase
import me.him188.ani.app.domain.media.selector.MediaSelectorAutoSelectUseCaseImpl
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.media.selector.PlayedWebLine
import me.him188.ani.app.domain.media.selector.ReplayBrowseMemoryUseCase
import me.him188.ani.app.domain.media.selector.ReplayMissReason
import me.him188.ani.app.domain.media.selector.ReplayResult
import me.him188.ani.app.domain.media.selector.SelectTrigger
import me.him188.ani.app.domain.mediasource.GetMediaSelectorSourceTiersUseCase
import me.him188.ani.app.domain.mediasource.GetPreferredWebMediaSourceUseCase
import me.him188.ani.app.domain.mediasource.codec.MediaSourceTier
import me.him188.ani.app.domain.settings.GetMediaSelectorSettingsFlowUseCase
import me.him188.ani.app.domain.settings.GetVideoScaffoldConfigUseCase
import me.him188.ani.datasources.api.CachedMedia
import me.him188.ani.datasources.api.DefaultMedia
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.utils.coroutines.childScope
import me.him188.ani.utils.io.createDirectories
import me.him188.ani.utils.io.deleteRecursively
import me.him188.ani.utils.io.inSystem
import me.him188.ani.utils.io.resolve
import me.him188.ani.utils.io.writeBytes
import org.openani.mediamp.PlaybackErrorCode
import org.openani.mediamp.PlaybackException
import org.openani.mediamp.source.UriMediaData
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AutoSelectExtensionTest : AbstractPlayerExtensionTest() {
    private val defaultSettings = MediaSelectorSettings.AllVisible.copy(
        preferKind = null,
        hideSingleEpisodeForCompleted = false,
        preferSeasons = true,
        autoEnableLastSelected = false,
        fastSelectWebKind = false,
    )

    private val mediaSelectorSettings = MutableStateFlow(
        defaultSettings,
    )
    val preferredWebMediaSource = MutableStateFlow<String?>(null)

    /**
     * 自动选择被启动的次数. 回放命中后必须为 0: 真实 use case 在已有选择时本来就立即返回, 只看 `selected` 分辨不出扩展有没有跳过它.
     */
    private var autoSelectCalls = 0

    data class Context(
        val scope: CoroutineScope,
        val suite: EpisodePlayerTestSuite,
        val state: EpisodeFetchSelectPlayState,
    )

    private fun TestScope.createCase(
        extensions: List<EpisodePlayerExtensionFactory<*>> = listOf(AutoSelectExtension),
        config: (scope: CoroutineScope, suite: EpisodePlayerTestSuite) -> Unit = { _, _ -> },
    ): Context {
        contract {
            callsInPlace(config, InvocationKind.EXACTLY_ONCE)
        }

        val testScope = this.childScope()
        val suite = EpisodePlayerTestSuite(this, testScope)
        suite.registerComponent<GetMediaSelectorSettingsFlowUseCase> {
            GetMediaSelectorSettingsFlowUseCase { mediaSelectorSettings }
        }
        autoSelectCalls = 0
        suite.registerComponent<MediaSelectorAutoSelectUseCase> {
            val impl = MediaSelectorAutoSelectUseCaseImpl(koin)
            object : MediaSelectorAutoSelectUseCase {
                override suspend fun invoke(
                    session: MediaFetchSession,
                    mediaSelector: MediaSelector,
                    lastPlayed: PlayedWebLine?,
                    failedLines: Set<PlayedWebLine>,
                ): MediaAutoSelectOutcome {
                    autoSelectCalls++
                    return impl(session, mediaSelector, lastPlayed, failedLines)
                }
            }
        }
        suite.registerComponent<MediaResolver> {
            TestUniversalMediaResolver
        }
        suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
            GetMediaSelectorSourceTiersUseCase {
                flowOf(MediaSelectorSourceTiers.Empty)
            }
        }
        suite.registerComponent<GetPreferredWebMediaSourceUseCase> {
            GetPreferredWebMediaSourceUseCase { preferredWebMediaSource }
        }
        suite.registerComponent<ReplayBrowseMemoryUseCase> {
            ReplayBrowseMemoryUseCase { _, _, _ -> ReplayResult.NotFound(ReplayMissReason.NO_MEMORY) }
        }
        // 与生产的 CreateMediaFetchSelectBundleFlowUseCaseImpl 同形: bundle 由 infoBundleFlow 派生,
        // 因此扩展拿到 bundle 时 infoBundleFlow.replayCache 已有本集信息, 回放才会被调用.
        suite.registerComponent<CreateMediaFetchSelectBundleFlowUseCase> {
            CreateMediaFetchSelectBundleFlowUseCase { infoBundleFlow ->
                val builder = suite.mediaSelectorTestBuilder
                val fetchSession = builder.createMediaFetchSession(builder.createMediaFetcher())
                val bundle = MediaFetchSelectBundle(fetchSession, builder.createMediaSelector(fetchSession))
                infoBundleFlow.map { it?.let { bundle } }.distinctUntilChanged()
            }
        }

        // set null by default
        preferredWebMediaSource.value = null
        config(testScope, suite)


        val state = suite.createState(extensions)
        state.onUIReady()
        advanceUntilIdle()
        return Context(testScope, suite, state)
    }

    @Test
    fun `auto select default`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
        }
        val (testScope, suite, state) = context

        initializeTest(suite)
        startMediaFetcher(state, testScope)

        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1")
        web1.complete(listOf(myMedia))
        advanceUntilIdle() // Performs auto select

        // Check result.
        state.assertSelected(myMedia, suite)

        testScope.cancel()
    }

    @Test
    fun `auto select cached - control group`() = runTest {
        val cached: CompletableDeferred<List<Media>>
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            cached = suite.mediaSelectorTestBuilder.delayedMediaSource("cached")
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
        }
        val (testScope, suite, state) = context

        initializeTest(suite, preference = MediaPreference.Any.copy(alliance = "alliance2"))
        startMediaFetcher(state, testScope)

        val cachedMedia = suite.mediaSelectorTestBuilder.createMedia(
            "cached",
            kind = MediaSourceKind.WEB,
            alliance = "alliance1",
        )
        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1", alliance = "alliance2")
        cached.complete(listOf(cachedMedia))
        web1.complete(listOf(myMedia))
        advanceUntilIdle() // Performs auto select

        // Check result.
        state.assertSelected(myMedia, suite) // "cached" is WEB

        testScope.cancel()
    }

    @Test
    fun `auto select cached - test group`() = runTest {
        val cached: CompletableDeferred<List<Media>>
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            cached = suite.mediaSelectorTestBuilder.delayedMediaSource("cached")
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
        }
        val (testScope, suite, state) = context

        initializeTest(suite, preference = MediaPreference.Any.copy(alliance = "alliance2"))
        startMediaFetcher(state, testScope)

        val cachedMedia = suite.mediaSelectorTestBuilder.createMedia(
            "cached",
            kind = MediaSourceKind.LocalCache,
            alliance = "alliance1",
        )
        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1", alliance = "alliance2")
        cached.complete(listOf(cachedMedia))
        web1.complete(listOf(myMedia))
        advanceUntilIdle() // Performs auto select

        // Check result.
        state.assertSelected(cachedMedia, suite) // "cached" is LocalCache, must be selected

        testScope.cancel()
    }


    @Test
    fun `fast select web - control group`() = runTest {
        val bt1: CompletableDeferred<List<Media>>
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            bt1 = suite.mediaSelectorTestBuilder.delayedMediaSource("bt1")
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
        }
        val (testScope, suite, state) = context

        initializeTest(
            suite,
            mediaSelectorSettings = defaultSettings.copy(
                fastSelectWebKind = true,
                preferKind = MediaSourceKind.BitTorrent,
            ),
        ) // NOTE: settings disabled
        startMediaFetcher(state, testScope)

        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1")
        web1.complete(listOf(myMedia))
        // bt1 does not complete
        advanceUntilIdle() // Performs auto select

        // Check result.
        state.assertSelected(null, suite)

        testScope.cancel()
    }

    @Test
    fun `fast select web - test group`() = runTest {
        val bt1: CompletableDeferred<List<Media>>
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            bt1 = suite.mediaSelectorTestBuilder.delayedMediaSource("bt1", kind = MediaSourceKind.BitTorrent)
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1", kind = MediaSourceKind.WEB)
        }
        val (testScope, suite, state) = context

        initializeTest(
            suite,
            mediaSelectorSettings = defaultSettings.copy(fastSelectWebKind = true, preferKind = MediaSourceKind.WEB),
        ) // NOTE: settings ENABLED
        startMediaFetcher(state, testScope)

        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1", kind = MediaSourceKind.WEB)
        web1.complete(listOf(myMedia))
        // bt1 does not complete
        advanceUntilIdle() // Performs auto select

        // Check result.
        state.assertSelected(myMedia, suite)

        testScope.cancel()
    }

    @Test
    fun `select preferred web source - control group`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val web2: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1", kind = MediaSourceKind.WEB)
            web2 = suite.mediaSelectorTestBuilder.delayedMediaSource("web2", kind = MediaSourceKind.WEB)
        }
        val (testScope, suite, state) = context

        // NOTE: No preferred source is set (GetPreferredWebMediaSourceUseCase returns null by default)
        initializeTest(suite)
        startMediaFetcher(state, testScope)

        val media1 = suite.mediaSelectorTestBuilder.createMedia("web1", kind = MediaSourceKind.WEB)
        val media2 = suite.mediaSelectorTestBuilder.createMedia("web2", kind = MediaSourceKind.WEB)
        web1.complete(listOf(media1))
        web2.complete(listOf(media2))
        advanceUntilIdle() // Performs auto select

        // Check result: should fall back to default selection (first available)
        state.assertSelected(media1, suite)

        testScope.cancel()
    }

    @Test
    fun `select preferred web source - test group`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val web2: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1", kind = MediaSourceKind.WEB)
            web2 = suite.mediaSelectorTestBuilder.delayedMediaSource("web2", kind = MediaSourceKind.WEB)
            preferredWebMediaSource.value = "web2" // Set preferred source
        }
        val (testScope, suite, state) = context

        initializeTest(suite)
        startMediaFetcher(state, testScope)

        val media1 = suite.mediaSelectorTestBuilder.createMedia("web1", kind = MediaSourceKind.WEB)
        val media2 = suite.mediaSelectorTestBuilder.createMedia("web2", kind = MediaSourceKind.WEB)
        web1.complete(listOf(media1))
        web2.complete(listOf(media2))
        advanceUntilIdle() // Performs auto select

        // Check result: should select from the preferred source "web2"
        state.assertSelected(media2, suite)

        testScope.cancel()
    }

    @Test
    fun `replay hit skips auto select`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val memoryMedia: Media
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
            memoryMedia = suite.mediaSelectorTestBuilder.createMedia("web-memory")
            suite.registerComponent<ReplayBrowseMemoryUseCase> {
                ReplayBrowseMemoryUseCase { _, _, mediaSelector ->
                    mediaSelector.select(memoryMedia)
                    ReplayResult.Selected
                }
            }
        }
        val (testScope, suite, state) = context

        // 回放在会话启动时已经完成选择, 不等查询结果
        state.assertSelected(memoryMedia, suite)

        startMediaFetcher(state, testScope)
        web1.complete(listOf(suite.mediaSelectorTestBuilder.createMedia("web1")))
        advanceUntilIdle() // 自动选择没有启动, 查询结果不会覆盖回放的选择

        state.assertSelected(memoryMedia, suite)
        assertEquals(0, autoSelectCalls, "回放命中时不启动自动选择")

        testScope.cancel()
    }

    @Test
    fun `replay miss falls back to auto select`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val replayCalls = mutableListOf<Pair<Int, EpisodeInfo>>()
        var selectedAtReplay: Media? = null
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            suite.registerComponent<ReplayBrowseMemoryUseCase> {
                ReplayBrowseMemoryUseCase { subjectId, episodeInfo, mediaSelector ->
                    replayCalls += subjectId to episodeInfo
                    selectedAtReplay = mediaSelector.selected.value
                    ReplayResult.NotFound(ReplayMissReason.NO_MEMORY)
                }
            }
        }
        val (testScope, suite, state) = context

        initializeTest(suite)
        startMediaFetcher(state, testScope)

        val myMedia = suite.mediaSelectorTestBuilder.createMedia("web1")
        web1.complete(listOf(myMedia))
        advanceUntilIdle() // Performs auto select

        state.assertSelected(myMedia, suite)
        // 回放先于自动选择, 只调用一次, 调用时还没有选择
        val (replayedSubjectId, replayedEpisodeInfo) = replayCalls.single()
        assertEquals(subjectId, replayedSubjectId)
        assertEquals(initialEpisodeId, replayedEpisodeInfo.episodeId)
        assertNull(selectedAtReplay)
        assertEquals(1, autoSelectCalls, "回放未命中才启动自动选择")

        testScope.cancel()
    }

    @Test
    fun `local cache for this episode skips replay`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val cachedMedia: CachedMedia
        var replayCalls = 0
        val context = createCase { _, suite ->
            val cache = suite.mediaSelectorTestBuilder.delayedMediaSource("cache", kind = MediaSourceKind.LocalCache)
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
            suite.registerComponent<ReplayBrowseMemoryUseCase> {
                ReplayBrowseMemoryUseCase { _, _, _ ->
                    replayCalls++
                    ReplayResult.NotFound(ReplayMissReason.NO_MEMORY)
                }
            }
            // 本地源是毫秒级完成的, 会话启动前就已有结果; 缓存记录覆盖本集 (夹具的选择器上下文取自查询请求, 即第 1 话).
            val origin = suite.mediaSelectorTestBuilder.createMedia("cache", kind = MediaSourceKind.WEB)
            cachedMedia = CachedMedia(origin, cacheMediaSourceId = "cache", download = origin.download)
            cache.complete(listOf(cachedMedia))
        }
        val (testScope, suite, state) = context

        startMediaFetcher(state, testScope)
        web1.complete(listOf(suite.mediaSelectorTestBuilder.createMedia("web1")))
        advanceUntilIdle() // Performs auto select

        state.assertSelected(cachedMedia, suite) // 本地缓存由自动选择选中
        assertEquals(0, replayCalls, "有本集的本地缓存时不回放")

        testScope.cancel()
    }

    private suspend fun EpisodeFetchSelectPlayState.assertSelected(
        expected: Media?,
        suite: EpisodePlayerTestSuite
    ) {
        val mediaSelector = mediaSelectorFlow.first()!!
        assertEquals(expected, mediaSelector.selected.first())
        if (expected == null) {
            assertEquals(null, suite.player.mediaData.first())
        } else {
            assertIs<UriMediaData>(suite.player.mediaData.filterNotNull().first()) // Player is playing
            assertEquals(0, suite.player.currentPositionMillis.value) // State is reset
        }
    }

    /**
     * 在临时文件夹里创建 [names], 播放第 1 集的 `Title - 01.mkv`, 然后执行 [block].
     */
    private suspend fun TestScope.withLocalFiles(
        vararg names: String,
        episodeName: Flow<String> = flowOf(""),
        block: suspend (context: Context, web1: CompletableDeferred<List<Media>>) -> Unit,
    ) {
        val directory = Path(SystemTemporaryDirectory, "ani-auto-select-${Random.nextLong()}").inSystem
        directory.createDirectories()
        names.forEach { directory.resolve(it).writeBytes(byteArrayOf(0)) }
        val web1: CompletableDeferred<List<Media>>
        val context = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
            // 每集有自己的集号和 MediaSelector, 与生产一致
            val originalInfo = suite.koin.get<GetSubjectEpisodeInfoBundleFlowUseCase>()
            suite.registerComponent<GetSubjectEpisodeInfoBundleFlowUseCase> {
                GetSubjectEpisodeInfoBundleFlowUseCase { ids ->
                    originalInfo(ids).combine(episodeName) { info, name ->
                        val number = EpisodeSort(info.episodeId - initialEpisodeId + 1)
                        info.copy(
                            episodeCollectionInfo = info.episodeCollectionInfo.copy(
                                episodeInfo = info.episodeInfo.copy(sort = number, ep = number, name = name),
                            ),
                        )
                    }
                }
            }
            registerPerEpisodeBundles(suite)
        }
        try {
            context.state.mediaSelectorFlow.filterNotNull().first()
                .selectTemporarily(LocalFileMedia.create(directory.resolve("Title - 01.mkv")), SelectTrigger.PICKED_FILE)
            advanceUntilIdle()
            block(context, web1)
        } finally {
            context.scope.cancel()
            directory.deleteRecursively()
        }
    }

    /**
     * 每集有自己的 MediaSelector, 共用一个查询会话, 与生产一致.
     */
    private fun registerPerEpisodeBundles(suite: EpisodePlayerTestSuite) {
        suite.registerComponent<CreateMediaFetchSelectBundleFlowUseCase> {
            CreateMediaFetchSelectBundleFlowUseCase { infoBundleFlow ->
                val builder = suite.mediaSelectorTestBuilder
                val fetchSession = builder.createMediaFetchSession(builder.createMediaFetcher())
                infoBundleFlow.distinctUntilChanged().map { info ->
                    info?.let { MediaFetchSelectBundle(fetchSession, builder.createMediaSelector(fetchSession)) }
                }
            }
        }
    }

    private suspend fun EpisodeFetchSelectPlayState.selectedTitle(): String? =
        mediaSelectorFlow.filterNotNull().first().selected.value?.originalTitle

    /**
     * 查找文件在 IO 线程上进行, 虚拟时间不会等它.
     */
    private suspend fun TestScope.awaitSelectedTitle(state: EpisodeFetchSelectPlayState, title: String?) {
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(5.seconds) {
                while (state.selectedTitle() != title) delay(10)
            }
        }
        advanceUntilIdle()
        assertEquals(title, state.selectedTitle())
    }

    @Test
    fun `continues with the local file of the new episode in the same folder`() = runTest {
        withLocalFiles("Title - 01.mkv", "Title - 02.mkv", "Title - 03.mkv", "Title - 02.ass") { (_, _, state), _ ->
            val callsBefore = autoSelectCalls
            state.switchEpisode(initialEpisodeId + 1)
            advanceUntilIdle()
            awaitSelectedTitle(state, "Title - 02.mkv")

            state.switchEpisode(initialEpisodeId + 2)
            advanceUntilIdle()
            awaitSelectedTitle(state, "Title - 03.mkv")
            assertEquals(callsBefore, autoSelectCalls, "接着播本地文件时不启动自动选择")
        }
    }

    @Test
    fun `keeps playing the local file when the episode info changes`() = runTest {
        val episodeName = MutableStateFlow("")
        withLocalFiles("Title - 01.mkv", "Title - 02.mkv", episodeName = episodeName) { (_, _, state), _ ->
            val selector = state.mediaSelectorFlow.filterNotNull().first()
            episodeName.value = "new name"
            advanceUntilIdle()
            assertNotSame(selector, state.mediaSelectorFlow.filterNotNull().first())
            awaitSelectedTitle(state, "Title - 01.mkv")
        }
    }

    @Test
    fun `falls back to auto select when the folder has no file for the new episode`() = runTest {
        withLocalFiles("Title - 01.mkv", "Title - 03.mkv") { (testScope, suite, state), web1 ->
            val online = suite.mediaSelectorTestBuilder.createMedia("web1")
            state.switchEpisode(initialEpisodeId + 1)
            advanceUntilIdle()
            startMediaFetcher(state, testScope)
            web1.complete(listOf(online))
            awaitSelectedTitle(state, online.originalTitle)
        }
    }

    @Test
    fun `does not return to local files after the user picks another media`() = runTest {
        withLocalFiles("Title - 01.mkv", "Title - 02.mkv") { (testScope, suite, state), web1 ->
            val online = suite.mediaSelectorTestBuilder.createMedia("web1")
            state.mediaSelectorFlow.filterNotNull().first().select(online)
            advanceUntilIdle()
            state.switchEpisode(initialEpisodeId + 1)
            advanceUntilIdle()
            startMediaFetcher(state, testScope)
            web1.complete(listOf(online))
            awaitSelectedTitle(state, online.originalTitle)
        }
    }

    /**
     * 第一集自动选中 web1, 然后自动换到 web2 的第二条线路并播放 [playFor], 再换到下一集.
     *
     * @return 下一集自动选中的资源.
     */
    private suspend fun TestScope.selectedInNextEpisodeAfterAutoSwitch(
        playFor: Duration,
        preferredSource: String? = null,
        preference: MediaPreference = MediaPreference.Any,
        beforeSwitchEpisode: suspend (MediaSelector, Media) -> Unit = { _, _ -> },
    ): String? {
        val web1: CompletableDeferred<List<Media>>
        val web2: CompletableDeferred<List<Media>>
        val (testScope, suite, state) = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            web2 = suite.mediaSelectorTestBuilder.delayedMediaSource("web2")
            registerPerEpisodeBundles(suite)
            preferredWebMediaSource.value = preferredSource
            // 自动选择启动时就读取设置, 所以要在创建播放状态之前设置
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
            suite.mediaSelectorTestBuilder.savedUserPreference.value = preference
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        val line2 = builder.createMedia("web2", alliance = "线路2").copy(mediaId = "web2.line2")
        web1.complete(listOf(builder.createMedia("web1")))
        web2.complete(listOf(builder.createMedia("web2", alliance = "线路1").copy(mediaId = "web2.line1"), line2))
        runCurrent()
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals(preferredSource ?: "web1", selector.selected.value?.mediaSourceId)

        selector.selectTemporarily(line2, SelectTrigger.AUTO_ERROR_SWITCH)
        runCurrent()
        assertTrue(suite.player.state.value.isPlaying)
        advanceTimeBy(playFor)
        runCurrent()
        beforeSwitchEpisode(selector, line2)
        runCurrent()

        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        val newSelector = state.mediaSelectorFlow.filterNotNull().first()
        assertNotSame(selector, newSelector)
        return newSelector.selected.value?.mediaId.also { testScope.cancel() }
    }

    @Test
    fun `next episode uses the line that played for a while`() = runTest {
        assertEquals("web2.line2", selectedInNextEpisodeAfterAutoSwitch(playFor = 31.seconds))
    }

    @Test
    fun `next episode ignores a source that only played briefly`() = runTest {
        assertEquals("web1.1", selectedInNextEpisodeAfterAutoSwitch(playFor = 10.seconds))
    }

    @Test
    fun `next episode is matched as usual after a manual choice`() = runTest {
        // 手动选择只对本集有效的资源 (没有写入偏好), 即使来自播放过的源
        assertEquals(
            "web1.1",
            selectedInNextEpisodeAfterAutoSwitch(playFor = 31.seconds) { selector, line2 ->
                selector.selectTemporarily((line2 as DefaultMedia).copy(mediaId = "web2.temp"))
                advanceTimeBy(1.minutes)
            },
        )
    }

    @Test
    fun `next episode prefers the manually chosen source over the one that played`() = runTest {
        assertEquals(
            "web1.1",
            selectedInNextEpisodeAfterAutoSwitch(playFor = 31.seconds, preferredSource = "web1"),
        )
    }

    @Test
    fun `next episode keeps the line that played when its source was chosen manually`() = runTest {
        // 手动选择会把线路和源一起写入偏好
        assertEquals(
            "web2.line2",
            selectedInNextEpisodeAfterAutoSwitch(
                playFor = 31.seconds, preferredSource = "web2",
                preference = MediaPreference.Any.copy(alliance = "线路1", mediaSourceId = "web2"),
            ),
        )
    }

    @Test
    fun `next episode uses the source that played when the saved preference names another one`() = runTest {
        // 记忆的源查询失败后只删除源的记忆, 条目偏好里仍是它
        assertEquals(
            "web2.line2",
            selectedInNextEpisodeAfterAutoSwitch(
                playFor = 31.seconds,
                preference = MediaPreference.Any.copy(alliance = "线路1", mediaSourceId = "web1"),
            ),
        )
    }

    @Test
    fun `preferring BT ignores the web source that played when BT was missing`() = runTest {
        val bt: CompletableDeferred<List<Media>>
        val web: CompletableDeferred<List<Media>>
        val (testScope, suite, state) = createCase { _, suite ->
            bt = suite.mediaSelectorTestBuilder.delayedMediaSource("bt", kind = MediaSourceKind.BitTorrent)
            web = suite.mediaSelectorTestBuilder.delayedMediaSource("web")
            registerPerEpisodeBundles(suite)
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.BitTorrent)
            suite.mediaSelectorTestBuilder.mediaSelectorSettings.value = mediaSelectorSettings.value
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        web.complete(listOf(builder.createMedia("web")))
        runCurrent()
        val selector = state.mediaSelectorFlow.filterNotNull().first()
        selector.selectTemporarily(builder.createMedia("web"), SelectTrigger.AUTO_STARTUP)
        advanceTimeBy(31.seconds)
        runCurrent()

        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        assertNull(state.mediaSelectorFlow.filterNotNull().first().selected.value) // 仍在等 BT
        bt.complete(listOf(builder.createMedia("bt", kind = MediaSourceKind.BitTorrent)))
        runCurrent()
        assertEquals("bt", state.mediaSelectorFlow.filterNotNull().first().selected.value?.mediaSourceId)
        testScope.cancel()
    }

    @Test
    fun `failed lines are tried last across episodes and after C fails D is tried before A and B`() = runTest {
        val sources = linkedMapOf<String, CompletableDeferred<List<Media>>>()
        val (testScope, suite, state) = createCase(
            extensions = listOf(AutoSelectExtension, SwitchMediaOnPlayerErrorExtension),
        ) { _, suite ->
            listOf("webA", "webB", "webC", "webD").forEach { id ->
                sources[id] = suite.mediaSelectorTestBuilder.delayedMediaSource(id)
            }
            registerPerEpisodeBundles(suite)
            suite.registerComponent<GetVideoScaffoldConfigUseCase> {
                GetVideoScaffoldConfigUseCase {
                    flowOf(VideoScaffoldConfig.AllDisabled.copy(autoSwitchMediaOnPlayerError = true))
                }
            }
            suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
                GetMediaSelectorSourceTiersUseCase {
                    flowOf(
                        MediaSelectorSourceTiers(
                            mapOf(
                                "webA" to MediaSourceTier(0u),
                                "webB" to MediaSourceTier(1u),
                                "webC" to MediaSourceTier(2u),
                                "webD" to MediaSourceTier(3u),
                            ),
                        ),
                    )
                }
            }
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        sources.forEach { (id, deferred) ->
            deferred.complete(listOf(builder.createMedia(id, alliance = "线路1")))
        }
        runCurrent()

        val ep1Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webA", ep1Selector.selected.value?.mediaSourceId)

        // A 失败 -> 切到 B
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "A failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webB", ep1Selector.selected.value?.mediaSourceId)

        // B 失败 -> 切到 C
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "B failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webC", ep1Selector.selected.value?.mediaSourceId)

        // C 播放 30 秒
        assertTrue(suite.player.state.value.isPlaying)
        advanceTimeBy(31.seconds)
        runCurrent()

        // 下一集直接从 C 开始
        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        val ep2Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertNotSame(ep1Selector, ep2Selector)
        assertEquals("webC", ep2Selector.selected.value?.mediaSourceId)

        // 第 2 集 C 也失败 -> 优先试未失败的 D, 而不是 tier 更高的已失败 A/B
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "C failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webD", ep2Selector.selected.value?.mediaSourceId)

        testScope.cancel()
    }

    @Test
    fun `preferred source failed and C played starts next episode with C while keeping preference and manual choice clears failure`() =
        runTest {
            val sources = linkedMapOf<String, CompletableDeferred<List<Media>>>()
            val (testScope, suite, state) = createCase(
                extensions = listOf(AutoSelectExtension, SwitchMediaOnPlayerErrorExtension),
            ) { _, suite ->
                listOf("webA", "webC").forEach { id ->
                    sources[id] = suite.mediaSelectorTestBuilder.delayedMediaSource(id)
                }
                registerPerEpisodeBundles(suite)
                preferredWebMediaSource.value = "webA"
                suite.registerComponent<GetVideoScaffoldConfigUseCase> {
                    GetVideoScaffoldConfigUseCase {
                        flowOf(VideoScaffoldConfig.AllDisabled.copy(autoSwitchMediaOnPlayerError = true))
                    }
                }
                suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
                    GetMediaSelectorSourceTiersUseCase {
                        flowOf(
                            MediaSelectorSourceTiers(
                                mapOf("webA" to MediaSourceTier(0u), "webC" to MediaSourceTier(2u)),
                            ),
                        )
                    }
                }
                mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
                suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
            }
            startMediaFetcher(state, testScope)
            val builder = suite.mediaSelectorTestBuilder
            val mediaA = builder.createMedia("webA", alliance = "线路1")
            val mediaC = builder.createMedia("webC", alliance = "线路1")
            sources["webA"]!!.complete(listOf(mediaA))
            sources["webC"]!!.complete(listOf(mediaC))
            runCurrent()

            val ep1Selector = state.mediaSelectorFlow.filterNotNull().first()
            assertEquals("webA", ep1Selector.selected.value?.mediaSourceId)

            // 偏好源 A 失败 -> 自动切到 C 并播满 30 秒
            suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "A failed"))
            advanceTimeBy(2.seconds)
            runCurrent()
            assertEquals("webC", ep1Selector.selected.value?.mediaSourceId)
            advanceTimeBy(31.seconds)
            runCurrent()

            // 保存的偏好不变, 但下一集从 C 开始
            assertEquals("webA", preferredWebMediaSource.value)
            state.switchEpisode(initialEpisodeId + 1)
            runCurrent()
            val ep2Selector = state.mediaSelectorFlow.filterNotNull().first()
            assertEquals("webC", ep2Selector.selected.value?.mediaSourceId)

            // 本次访问手动选择 A -> 清除 A 的失败记录, 下一集重新从 A 开始
            ep2Selector.select(mediaA)
            runCurrent()
            state.switchEpisode(initialEpisodeId + 2)
            runCurrent()
            val ep3Selector = state.mediaSelectorFlow.filterNotNull().first()
            assertEquals("webA", ep3Selector.selected.value?.mediaSourceId)

            testScope.cancel()
        }

    @Test
    fun `pause and buffering during first 30 seconds accumulate total playing time`() = runTest {
        val web1: CompletableDeferred<List<Media>>
        val web2: CompletableDeferred<List<Media>>
        val (testScope, suite, state) = createCase { _, suite ->
            web1 = suite.mediaSelectorTestBuilder.delayedMediaSource("web1")
            web2 = suite.mediaSelectorTestBuilder.delayedMediaSource("web2")
            registerPerEpisodeBundles(suite)
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        val line2 = builder.createMedia("web2", alliance = "线路2").copy(mediaId = "web2.line2")
        web1.complete(listOf(builder.createMedia("web1")))
        web2.complete(listOf(line2))
        runCurrent()

        val ep1Selector = state.mediaSelectorFlow.filterNotNull().first()
        ep1Selector.selectTemporarily(line2, SelectTrigger.AUTO_ERROR_SWITCH)
        runCurrent()
        assertTrue(suite.player.state.value.isPlaying)

        // 12s 播放 + 10s 暂停 + 10s 播放 + 8s 缓冲 + 9s 播放 = 累计 31s (单段最长仅 12s)
        advanceTimeBy(12.seconds)
        suite.player.pause()
        runCurrent()
        advanceTimeBy(10.seconds)
        suite.player.resume()
        runCurrent()
        advanceTimeBy(10.seconds)
        suite.player.injectStall(true)
        runCurrent()
        advanceTimeBy(8.seconds)
        suite.player.injectStall(false)
        runCurrent()
        advanceTimeBy(9.seconds)
        runCurrent()

        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        val ep2Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("web2.line2", ep2Selector.selected.value?.mediaId)

        testScope.cancel()
    }

    @Test
    fun `previous media still playing when a failed line is selected does not clear its failure`() = runTest {
        val sources = linkedMapOf<String, CompletableDeferred<List<Media>>>()
        val (testScope, suite, state) = createCase(
            extensions = listOf(AutoSelectExtension, SwitchMediaOnPlayerErrorExtension),
        ) { _, suite ->
            listOf("webA", "webB", "webD").forEach { id ->
                sources[id] = suite.mediaSelectorTestBuilder.delayedMediaSource(id)
            }
            registerPerEpisodeBundles(suite)
            suite.registerComponent<GetVideoScaffoldConfigUseCase> {
                GetVideoScaffoldConfigUseCase {
                    flowOf(VideoScaffoldConfig.AllDisabled.copy(autoSwitchMediaOnPlayerError = true))
                }
            }
            suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
                GetMediaSelectorSourceTiersUseCase {
                    flowOf(
                        MediaSelectorSourceTiers(
                            mapOf(
                                "webA" to MediaSourceTier(0u),
                                "webB" to MediaSourceTier(1u),
                                "webD" to MediaSourceTier(2u),
                            ),
                        ),
                    )
                }
            }
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        val mediaA = builder.createMedia("webA", alliance = "线路1")
        val mediaB = builder.createMedia("webB", alliance = "线路1")
        val mediaD = builder.createMedia("webD", alliance = "线路1")
        sources["webA"]!!.complete(listOf(mediaA))
        sources["webB"]!!.complete(listOf(mediaB))
        sources["webD"]!!.complete(listOf(mediaD))
        runCurrent()

        val ep1Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webA", ep1Selector.selected.value?.mediaSourceId)

        // A 失败 -> 切到 B 并处于播放中 (isPlaying = true)
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "A failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webB", ep1Selector.selected.value?.mediaSourceId)
        assertTrue(suite.player.state.value.isPlaying)

        // 仍在播放旧资源 B 时自动选回 A, 但未播满 30 秒就切集 -> A 的失败记录不应被清除
        ep1Selector.selectTemporarily(mediaA, SelectTrigger.AUTO_ERROR_SWITCH)
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()

        // 下一集应选未失败的 B (而非 tier 更高的已失败 A)
        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        val ep2Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webB", ep2Selector.selected.value?.mediaSourceId)

        testScope.cancel()
    }

    @Test
    fun `failed line is forgotten once it plays 30 seconds again`() = runTest {
        val sources = linkedMapOf<String, CompletableDeferred<List<Media>>>()
        val (testScope, suite, state) = createCase(
            extensions = listOf(AutoSelectExtension, SwitchMediaOnPlayerErrorExtension),
        ) { _, suite ->
            listOf("webA", "webB").forEach { id ->
                sources[id] = suite.mediaSelectorTestBuilder.delayedMediaSource(id)
            }
            registerPerEpisodeBundles(suite)
            suite.registerComponent<GetVideoScaffoldConfigUseCase> {
                GetVideoScaffoldConfigUseCase {
                    flowOf(VideoScaffoldConfig.AllDisabled.copy(autoSwitchMediaOnPlayerError = true))
                }
            }
            suite.registerComponent<GetMediaSelectorSourceTiersUseCase> {
                GetMediaSelectorSourceTiersUseCase {
                    flowOf(
                        MediaSelectorSourceTiers(
                            mapOf("webA" to MediaSourceTier(0u), "webB" to MediaSourceTier(2u)),
                        ),
                    )
                }
            }
            mediaSelectorSettings.value = defaultSettings.copy(preferKind = MediaSourceKind.WEB, fastSelectWebKind = true)
            suite.mediaSelectorTestBuilder.savedUserPreference.value = MediaPreference.Any
        }
        startMediaFetcher(state, testScope)
        val builder = suite.mediaSelectorTestBuilder
        val mediaA = builder.createMedia("webA", alliance = "线路1")
        val mediaB = builder.createMedia("webB", alliance = "线路1")
        sources["webA"]!!.complete(listOf(mediaA))
        sources["webB"]!!.complete(listOf(mediaB))
        runCurrent()

        // 第 1 集 A 失败 -> 切到 B (仅播 5 秒, 不满 30 秒)
        val ep1Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webA", ep1Selector.selected.value?.mediaSourceId)
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "A failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webB", ep1Selector.selected.value?.mediaSourceId)
        advanceTimeBy(5.seconds)
        runCurrent()

        // 第 2 集先选未失败的 B -> B 失败 -> 只剩已失败的 A, 切回 A 并播满 30 秒 -> 清除 A 的失败记录
        state.switchEpisode(initialEpisodeId + 1)
        runCurrent()
        val ep2Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webB", ep2Selector.selected.value?.mediaSourceId)
        suite.player.injectError(PlaybackException(PlaybackErrorCode.IO, "B failed"))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("webA", ep2Selector.selected.value?.mediaSourceId)
        advanceTimeBy(31.seconds)
        runCurrent()

        // 第 3 集 A 的失败记录已清除, 恢复为优先
        state.switchEpisode(initialEpisodeId + 2)
        runCurrent()
        val ep3Selector = state.mediaSelectorFlow.filterNotNull().first()
        assertEquals("webA", ep3Selector.selected.value?.mediaSourceId)

        testScope.cancel()
    }

    private fun startMediaFetcher(
        state: EpisodeFetchSelectPlayState,
        testScope: CoroutineScope
    ) {
        // MediaFetcher is lazy. We perform fetching in testScope (i.e. foreground). `advanceUntilIdle` will wait for the fetching to complete.
        state.mediaFetchSessionFlow.filterNotNull().flatMapLatest { it.cumulativeResults }.launchIn(testScope)
    }

    private suspend fun TestScope.initializeTest(
        suite: EpisodePlayerTestSuite,
        mediaSelectorSettings: MediaSelectorSettings =
            defaultSettings.copy(preferKind = null),
        preference: MediaPreference = MediaPreference.Any,
    ) {
        this@AutoSelectExtensionTest.mediaSelectorSettings.value = mediaSelectorSettings
        suite.mediaSelectorTestBuilder.savedUserPreference.value = preference

        // Initialize
        advanceUntilIdle()
        assertEquals(null, suite.player.mediaData.first())
    }
}
