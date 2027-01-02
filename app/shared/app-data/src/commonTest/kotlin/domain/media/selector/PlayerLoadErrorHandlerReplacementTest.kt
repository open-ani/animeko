/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.io.files.Path
import me.him188.ani.app.domain.media.LocalFileMedia
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.selector.testFramework.FetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.collectEvents
import me.him188.ani.app.domain.media.selector.testFramework.runFetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.tier
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandler
import me.him188.ani.app.domain.player.extension.PlayerLoadErrorHandling
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.MediaSourceKind.WEB
import me.him188.ani.test.DisabledOnNative
import me.him188.ani.utils.io.inSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * [PlayerLoadErrorHandler.findReplacement]: 不写入选择地回答 "现在失败的话 [PlayerLoadErrorHandler.handleError] 会换到哪个资源".
 * 每个用例先问 [PlayerLoadErrorHandler.findReplacement], 再让 [PlayerLoadErrorHandler.handleError] 真的处理一次, 两者的答案要一致.
 */
@DisabledOnNative // TODO: ContextParameters crashes on Native
class PlayerLoadErrorHandlerReplacementTest {
    @Test
    fun `the replacement is the media that handleError switches to`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        val mediaB = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        sources.webB.complete(mediaB)
        testScope().runCurrent()
        val failed = selector.filteredCandidatesMedia.first().single { it.mediaId == mediaA.mediaId }
        selector.select(failed)
        val handler = handler()

        val events = selector.collectEvents {
            assertEquals(mediaB.mediaId, handler.findReplacement(session, selector, failed)?.mediaId)
        }
        // 只是问一下: 不换源, 不拉黑
        events.expectNoEvents()
        assertEquals(failed, selector.selected.value)
        assertEquals(emptySet(), handler.blacklist)

        assertEquals(mediaB.mediaId, handleErrorAndGetSelected(handler, session, failed))
    }

    @Test
    fun `a high tier replacement that handleError picks after its fallback delay is found right away`() =
        runFetchMediaSelectorTestSuite {
            initSubject("test")
            val (_, session, sources) = configureFetchSession {
                object {
                    val webA by web { tier = 1 }
                    val pending by web { tier = 0 }
                }
            }
            val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
            val mediaB = media(kind = WEB, subjectName = initApi.subjectName)
            sources.webA.complete(mediaA, mediaB)
            testScope().runCurrent()
            val failed = selector.filteredCandidatesMedia.first().single { it.mediaId == mediaA.mediaId }
            selector.select(failed)
            val handler = handler()

            assertEquals(mediaB.mediaId, handler.findReplacement(session, selector, failed)?.mediaId)
            assertEquals(mediaB.mediaId, handleErrorAndGetSelected(handler, session, failed))
        }

    @Test
    fun `there is no replacement for the only candidate`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        testScope().runCurrent()
        val failed = selector.filteredCandidatesMedia.first().single()
        selector.select(failed)
        val handler = handler()

        assertNull(handler.findReplacement(session, selector, failed))
        assertNull(handleErrorAndGetSelected(handler, session, failed))
    }

    @Test
    fun `media selected before in this session are not replacements`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        val mediaB = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        sources.webB.complete(mediaB)
        testScope().runCurrent()
        val candidates = selector.filteredCandidatesMedia.first()
        val handler = handler()
        val observing = testScope().launch(start = CoroutineStart.UNDISPATCHED) {
            handler.observeMediaSelectorBlacklist(flowOf(selector))
        }
        testScope().runCurrent()

        // 先播 B, 再换到 A: B 已经试过了
        selector.select(candidates.single { it.mediaId == mediaB.mediaId })
        val failed = candidates.single { it.mediaId == mediaA.mediaId }
        selector.select(failed)
        testScope().runCurrent()
        assertEquals(setOf(mediaB.mediaId), handler.blacklist)

        assertNull(handler.findReplacement(session, selector, failed))
        assertNull(handleErrorAndGetSelected(handler, session, failed))
        observing.cancel()
    }

    @Test
    fun `BT media are not replacements`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val bt1 by bt()
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        sources.bt1.complete(media(kind = MediaSourceKind.BitTorrent, subjectName = initApi.subjectName))
        testScope().runCurrent()
        val failed = selector.filteredCandidatesMedia.first().single { it.mediaId == mediaA.mediaId }
        selector.select(failed)
        val handler = handler()

        assertNull(handler.findReplacement(session, selector, failed))
        assertNull(handleErrorAndGetSelected(handler, session, failed))
    }

    @Test
    fun `sources still being queried are not waited for`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val pending by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        testScope().runCurrent()
        val failed = selector.filteredCandidatesMedia.first().single()
        selector.select(failed)
        val handler = handler()

        assertNull(handler.findReplacement(session, selector, failed))
        assertNull(handleErrorAndGetSelected(handler, session, failed))
    }

    @Test
    fun `there is no replacement when the preferred kind is not WEB`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        sources.webB.complete(media(kind = WEB, subjectName = initApi.subjectName))
        testScope().runCurrent()
        val failed = selector.filteredCandidatesMedia.first().single { it.mediaId == mediaA.mediaId }
        selector.select(failed)

        for (preferKind in listOf(null, MediaSourceKind.BitTorrent)) {
            val handler = PlayerLoadErrorHandler(
                getPreferKind = { preferKind },
                getSourceTiers = { preferenceApi.sourceTiers!! },
            )
            assertNull(handler.findReplacement(session, selector, failed))
            assertNull(handleErrorAndGetSelected(handler, session, failed))
        }
    }

    @Test
    fun `there is no replacement for a dropped file`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
            }
        }
        sources.webA.complete(media(kind = WEB, subjectName = initApi.subjectName))
        testScope().runCurrent()
        val dropped = LocalFileMedia.create(Path("/videos/episode-01.mkv").inSystem)
        selector.selectTemporarily(dropped)
        val handler = handler()

        assertNull(handler.findReplacement(session, selector, dropped))
        assertNull(handleErrorAndGetSelected(handler, session, dropped))
    }

    @Test
    fun `there is no replacement for media that is no longer selected`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName)
        val mediaB = media(kind = WEB, subjectName = initApi.subjectName)
        sources.webA.complete(mediaA)
        sources.webB.complete(mediaB)
        testScope().runCurrent()
        val candidates = selector.filteredCandidatesMedia.first()
        selector.select(candidates.single { it.mediaId == mediaB.mediaId })

        assertNull(handler().findReplacement(session, selector, candidates.single { it.mediaId == mediaA.mediaId }))
    }

    @Test
    fun `slow line with only failed lines left has no replacement while handleError still switches`() =
        runFetchMediaSelectorTestSuite {
            initSubject("test")
            val (_, session, sources) = configureFetchSession {
                object {
                    val webSlow by web { tier = 0 }
                    val webFailed by web { tier = 0 }
                }
            }
            val slowMedia = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
            val failedMedia = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
            sources.webSlow.complete(slowMedia)
            sources.webFailed.complete(failedMedia)
            testScope().runCurrent()
            val candidates = selector.filteredCandidatesMedia.first()
            val slow = candidates.single { it.mediaId == slowMedia.mediaId }
            val failedLine = PlayedWebLine(sources.webFailed.instance.mediaSourceId, initApi.subjectName, "线路1")
            val recordedFailures = mutableSetOf(failedLine)
            selector.select(slow)

            val handler = PlayerLoadErrorHandler(
                getPreferKind = { WEB },
                getSourceTiers = { preferenceApi.sourceTiers!! },
                getFailedWebLines = { recordedFailures.toSet() },
                onWebLineFailed = { recordedFailures.add(it) },
            )

            // 打开超时检查不把已失败线路当成替代, 继续等待慢线路
            assertNull(handler.findReplacement(session, selector, slow))

            // 真正播放失败时仍可切到剩余的失败线路, 并记下当前失败线路
            assertEquals(failedMedia.mediaId, handleErrorAndGetSelected(handler, session, slow))
            assertEquals(
                setOf(
                    failedLine,
                    PlayedWebLine(sources.webSlow.instance.mediaSourceId, initApi.subjectName, "线路1"),
                ),
                recordedFailures,
            )
        }

    @Test
    fun `handleError tries unfailed line before previously failed lines`() = runFetchMediaSelectorTestSuite {
        initSubject("test")
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
                val webC by web { tier = 1 }
                val webD by web { tier = 2 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
        val mediaB = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
        val mediaC = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
        val mediaD = media(kind = WEB, subjectName = initApi.subjectName, alliance = "线路1")
        sources.webA.complete(mediaA)
        sources.webB.complete(mediaB)
        sources.webC.complete(mediaC)
        sources.webD.complete(mediaD)
        testScope().runCurrent()
        val candidates = selector.filteredCandidatesMedia.first()
        val currentC = candidates.single { it.mediaId == mediaC.mediaId }
        selector.select(currentC)

        val failedLines = mutableSetOf(
            PlayedWebLine(sources.webA.instance.mediaSourceId, initApi.subjectName, "线路1"),
            PlayedWebLine(sources.webB.instance.mediaSourceId, initApi.subjectName, "线路1"),
        )
        val handler = PlayerLoadErrorHandler(
            getPreferKind = { WEB },
            getSourceTiers = { preferenceApi.sourceTiers!! },
            getFailedWebLines = { failedLines.toSet() },
            onWebLineFailed = { failedLines.add(it) },
        )

        assertEquals(mediaD.mediaId, handler.findReplacement(session, selector, currentC)?.mediaId)
        assertEquals(mediaD.mediaId, handleErrorAndGetSelected(handler, session, currentC))
    }

    private fun FetchMediaSelectorTestSuite.handler() = PlayerLoadErrorHandler(
        getPreferKind = { WEB },
        getSourceTiers = { preferenceApi.sourceTiers!! },
    )

    /**
     * 让 [handler] 处理 [failed] 的失败, 返回它换上的资源; 没有换源时返回 `null`.
     */
    context(scope: TestScope)
    private suspend fun FetchMediaSelectorTestSuite.handleErrorAndGetSelected(
        handler: PlayerLoadErrorHandler,
        session: MediaFetchSession,
        failed: Media,
    ): String? {
        val job = testScope().async { handler.handleError(session, selector) }
        testScope().advanceUntilIdle()
        val handling = job.await()
        val selected = (handling as? PlayerLoadErrorHandling.Attempted)?.outcome?.selectedMedia
        assertEquals(selected ?: failed, selector.selected.value)
        return selected?.mediaId
    }

    context(scope: TestScope)
    private fun testScope(): TestScope = implicit()
}
