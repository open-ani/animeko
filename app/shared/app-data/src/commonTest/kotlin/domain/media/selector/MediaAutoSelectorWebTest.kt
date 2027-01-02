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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import me.him188.ani.app.data.models.preference.MediaPreference
import me.him188.ani.app.data.models.preference.MediaSelectorSettings
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.media.selector.testFramework.FetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.channelTiers
import me.him188.ani.app.domain.media.selector.testFramework.runFetchMediaSelectorTestSuite
import me.him188.ani.app.domain.media.selector.testFramework.tier
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceKind.LocalCache
import me.him188.ani.datasources.api.source.MediaSourceKind.WEB
import me.him188.ani.test.DisabledOnNative
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@DisabledOnNative
class MediaAutoSelectorWebTest {
    @Test
    fun `exact T0 at eight seconds beats an earlier fuzzy source`() = runFetchMediaSelectorTestSuite(cachingEnabled = true) {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val haixing by web { tier = 2 }
                val xifan by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.haixing.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        testScope().advanceTimeBy(5.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        testScope().advanceTimeBy(3.seconds)
        sources.xifan.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        assertEquals(sources.xifan.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `pending source keeps the fifteen second fuzzy deadline`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val pending by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        assertEquals(MatchMetadata.SubjectMatchKind.FUZZY, selector.filteredCandidates.first()
            .filterIsInstance<MaybeExcludedMedia.Included>().single().metadata.subjectMatchKind)
        testScope().advanceTimeBy(15.seconds)
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        testScope().runCurrent()
        assertEquals(sources.web1.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `pending T0 source keeps the five second exact deadline`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val high by web { tier = 1 }
                val pending by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.high.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        testScope().advanceTimeBy(5.seconds)
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        testScope().runCurrent()
        assertEquals(sources.high.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `finished sources with only exact high tier select it at once`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val high by web { tier = 1 }
                val empty by web { tier = 0 }
                val failed by web { tier = 0 }
                val captcha by web { tier = 0 }
                val disabled by web(enabled = false) { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.high.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.empty.complete(emptyList<Media>())
        sources.failed.result.completeExceptionally(IllegalStateException("Fetch failed"))
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        sources.captcha.requireCaptcha()
        testScope().runCurrent()
        assertEquals(sources.high.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
        assertEquals(0, sources.disabled.fetchCount)
    }

    @Test
    fun `finished sources with only fuzzy T0 select it at once`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val fuzzy by web { tier = 0 }
                val empty by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        assertNull(selector.selected.value)
        sources.empty.complete(emptyList<Media>())
        testScope().runCurrent()
        assertEquals(sources.fuzzy.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `finished sources select what the fifteen second deadline would select`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val fuzzy by web { tier = 0 }
                val exactLow by web { tier = 3 }
                val exactHigh by web { tier = 1 }
            }
        }
        val job = launchSelection(session)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        sources.exactLow.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.exactHigh.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        assertEquals(sources.exactHigh.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `rate limited source keeps the deadlines until it retries`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val high by web { tier = 1 }
                val limited by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.high.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.limited.rateLimit(retryAfter = 30.seconds)
        testScope().runCurrent()
        testScope().advanceTimeBy(5.seconds)
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        testScope().runCurrent()
        assertEquals(sources.high.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `first deadline selects exact by channel tier regardless of source order and preferences`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val first by web { tier = 2 }
                val second by web {
                    tier = 3
                    channelTiers("good" to 1)
                }
                val pending by web { tier = 0 }
            }
        }
        preferenceApi.savedUserPreference.value = MediaPreference.Any.copy(mediaSourceId = sources.first.instance.mediaSourceId)
        val job = launchSelection(session)
        sources.first.complete(media(kind = WEB, subjectName = "Example Series", resolution = "2160P"))
        sources.second.complete(media(kind = WEB, subjectName = "Example Series", alliance = "good", resolution = "720P"))
        testScope().runCurrent()
        assertNull(selector.selected.value)
        testScope().advanceTimeBy(5.seconds)
        testScope().runCurrent()
        assertEquals(sources.second.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `fuzzy stage still prefers exact T2 over fuzzy T0 in the same snapshot`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val fuzzy by web { tier = 0 }
                val exact by web { tier = 2 }
            }
        }
        val context = preferenceApi.mediaSelectorContext.value
        preferenceApi.mediaSelectorContext.value = context.copy(subjectFinished = null)
        val job = launchSelection(session)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        sources.exact.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().advanceTimeBy(15.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        // Both candidates become selectable after the fuzzy deadline.
        preferenceApi.mediaSelectorContext.value = context
        testScope().runCurrent()
        assertEquals(sources.exact.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `fuzzy fallback ranks by tier rather than source order`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val first by web { tier = 3 }
                val second by web { tier = 1 }
            }
        }
        val job = launchSelection(session)
        sources.first.complete(media(kind = WEB, subjectName = "Example Series Special"))
        sources.second.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        testScope().advanceTimeBy(15.seconds)
        testScope().runCurrent()
        assertEquals(sources.second.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `both deadlines begin after preferred source fails`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val remembered by web { tier = 2 }
                val fuzzy by web { tier = 0 }
                val pending by web { tier = 0 }
            }
        }
        val job = launchSelection(session, preferredSourceId = sources.remembered.instance.mediaSourceId)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        testScope().advanceTimeBy(20.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        sources.remembered.complete(emptyList<Media>())
        testScope().runCurrent()
        testScope().advanceTimeBy(15.seconds)
        assertNull(selector.selected.value)
        testScope().runCurrent()
        assertEquals(sources.fuzzy.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `pending remembered source holds finished sources until it returns nothing`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val remembered by web { tier = 0 }
                val high by web { tier = 2 }
            }
        }
        val job = launchSelection(session, preferredSourceId = sources.remembered.instance.mediaSourceId)
        sources.high.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        testScope().advanceTimeBy(20.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        sources.remembered.complete(emptyList<Media>())
        testScope().runCurrent()
        assertEquals(sources.high.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `remembered fuzzy source retains priority over ready exact T0`() = runFetchMediaSelectorTestSuite(cachingEnabled = true) {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val remembered by web { tier = 2 }
                val exact by web { tier = 0 }
            }
        }
        val job = launchSelection(session, preferredSourceId = sources.remembered.instance.mediaSourceId)
        sources.exact.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        assertNull(selector.selected.value)
        sources.remembered.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        assertEquals(sources.remembered.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `no candidates at fifteen seconds continues listening to pending source`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 2 }
            }
        }
        val job = launchSelection(session)
        testScope().runCurrent()
        testScope().advanceTimeBy(16.seconds)
        testScope().runCurrent()
        assertFalse(job.isCompleted)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        assertEquals(sources.web1.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `manual selection stops waiting and deadlines cannot overwrite it`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 2 }
            }
        }
        val job = launchSelection(session)
        testScope().runCurrent()
        val manual = media(kind = WEB, subjectName = "Example Series")
        selector.select(manual)
        testScope().runCurrent()
        assertTrue(job.isCompleted)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().advanceTimeBy(16.seconds)
        testScope().runCurrent()
        assertEquals(manual, selector.selected.value)
    }

    @Test
    fun `infinite tolerance never enables exact high tier or fuzzy fallback`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val exact by web { tier = 2 }
                val fuzzy by web { tier = 0 }
            }
        }
        val job = launchSelection(session, exactAfter = Duration.INFINITE)
        sources.exact.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        testScope().advanceTimeBy(120.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        job.cancel()
    }

    @Test
    fun `infinite fuzzy deadline lets finished sources select only exact matches`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val fuzzy by web { tier = 0 }
                val exact by web { tier = 2 }
            }
        }
        val job = launchSelection(session, fuzzyAfter = Duration.INFINITE)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        sources.exact.complete(emptyList<Media>())
        testScope().runCurrent()
        testScope().advanceTimeBy(120.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        job.cancel()
    }

    @Test
    fun `all empty sources finish without waiting for deadlines`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web()
            }
        }
        val job = launchSelection(session)
        sources.web1.complete(emptyList<Media>())
        testScope().runCurrent()
        assertTrue(job.isCompleted)
        assertNull(selector.selected.value)
    }

    @Test
    fun `standalone selection drives lazy fetch and sees all results when source completes`() = runFetchMediaSelectorTestSuite(cachingEnabled = true) {
        initWeb()
        val (_, session, sources) = configureFetchSession(startInBackground = false) {
            object {
                val web1 by web { tier = 0 }
            }
        }
        val job = launchSelection(session)
        sources.web1.complete(
            media(kind = WEB, subjectName = "Example Series Special"),
            media(kind = WEB, subjectName = "Example Series"),
        )
        testScope().runCurrent()
        assertEquals(1, sources.web1.fetchCount)
        assertEquals("Example Series", selector.selected.value?.properties?.subjectName)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `disabled fast select waits for all sources then selects fuzzy at once`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val web2 by web { tier = 0 }
            }
        }
        val job = launchSelection(session, fastSelect = false)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        testScope().advanceTimeBy(20.seconds)
        testScope().runCurrent()
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        sources.web2.complete(emptyList<Media>())
        testScope().runCurrent()
        assertEquals(sources.web1.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `disabled fast select keeps the fuzzy deadline behind a rate limited source`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val limited by web { tier = 0 }
            }
        }
        val job = launchSelection(session, fastSelect = false)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series Special"))
        sources.limited.rateLimit(retryAfter = 30.seconds)
        testScope().runCurrent()
        testScope().advanceTimeBy(15.seconds)
        assertNull(selector.selected.value)
        assertFalse(job.isCompleted)
        testScope().runCurrent()
        assertEquals(sources.web1.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `zero tolerance accepts exact high tier immediately but still delays fuzzy`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val fuzzy by web { tier = 0 }
                val exact by web { tier = 2 }
            }
        }
        val job = launchSelection(session, exactAfter = Duration.ZERO)
        sources.fuzzy.complete(media(kind = WEB, subjectName = "Example Series Special"))
        testScope().runCurrent()
        assertNull(selector.selected.value)
        sources.exact.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        assertEquals(sources.exact.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `automatic override does not overwrite a new manual choice while waiting`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 2 }
            }
        }
        val previous = media(kind = WEB, subjectName = "Example Series")
        selector.select(previous)
        val job = testScope().launch {
            MediaAutoSelector(selector).select(
                session,
                MediaAutoSelector.Config(web = MediaAutoSelector.Web(preferenceApi.sourceTiers!!)),
                expectedSelection = previous,
            )
        }
        testScope().runCurrent()
        val manual = media(kind = WEB, subjectName = "Example Series")
        selector.select(manual)
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series"))
        testScope().runCurrent()
        testScope().advanceTimeBy(15.seconds)
        testScope().runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(manual, selector.selected.value)
    }

    @Test
    fun `completed empty Web sources keep waiting for a pending cache`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web()
                val cached by localCache()
            }
        }
        val job = launchSelection(session)
        sources.web1.complete(emptyList<Media>())
        testScope().advanceTimeBy(15.seconds)
        testScope().runCurrent()
        assertFalse(job.isCompleted)
        assertNull(selector.selected.value)
        sources.cached.complete(media(kind = LocalCache, subjectName = "Example Series"))
        testScope().runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(sources.cached.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `last played line wins within the remembered source`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web()
            }
        }
        sources.web1.complete(
            media(kind = WEB, subjectName = "Example Series", alliance = "线路1"),
            media(kind = WEB, subjectName = "Example Series", alliance = "线路2"),
        )
        val sourceId = sources.web1.instance.mediaSourceId
        // 保存的偏好指向放不了的线路
        preferenceApi.savedUserPreference.value = MediaPreference.Any.copy(alliance = "线路1", mediaSourceId = sourceId)
        launchSelection(
            session, preferredSourceId = sourceId, lastPlayed = PlayedWebLine(sourceId, "Example Series", "线路2"),
        )
        testScope().runCurrent()
        assertEquals("线路2", selector.selected.value?.properties?.alliance)
    }

    @Test
    fun `remembered line is used when the last played line is gone`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web()
            }
        }
        sources.web1.complete(
            media(kind = WEB, subjectName = "Example Series", alliance = "线路3"),
            media(kind = WEB, subjectName = "Example Series", alliance = "线路1"),
        )
        val sourceId = sources.web1.instance.mediaSourceId
        preferenceApi.savedUserPreference.value = MediaPreference.Any.copy(alliance = "线路1", mediaSourceId = sourceId)
        launchSelection(
            session, preferredSourceId = sourceId, lastPlayed = PlayedWebLine(sourceId, "Example Series", "线路2"),
        )
        testScope().runCurrent()
        assertEquals("线路1", selector.selected.value?.properties?.alliance)
    }

    @Test
    fun `last played source is still used when it no longer has the line`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val web2 by web { tier = 3 }
            }
        }
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.web2.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        val sourceId = sources.web2.instance.mediaSourceId
        launchSelection(session, lastPlayed = PlayedWebLine(sourceId, "Example Series", "线路2"))
        testScope().runCurrent()
        assertEquals(sourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `last played page wins over another page with the same line`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web()
            }
        }
        sources.web1.complete(
            media(kind = WEB, subjectName = "Example Series Dubbed", alliance = "线路2"),
            media(kind = WEB, subjectName = "Example Series", alliance = "线路1"),
        )
        launchSelection(
            session, lastPlayed = PlayedWebLine(sources.web1.instance.mediaSourceId, "Example Series", "线路2"),
        )
        testScope().runCurrent()
        assertEquals("Example Series", selector.selected.value?.properties?.subjectName)
    }

    @Test
    fun `last played fuzzy page is used directly`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val web2 by web { tier = 3 }
            }
        }
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.web2.complete(media(kind = WEB, subjectName = "Example Series HD", alliance = "线路1"))
        val sourceId = sources.web2.instance.mediaSourceId
        launchSelection(session, lastPlayed = PlayedWebLine(sourceId, "Example Series HD", "线路1"))
        testScope().runCurrent()
        assertEquals(sourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `other fuzzy page of the last played source does not win over an exact match`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val web1 by web { tier = 0 }
                val web2 by web { tier = 3 }
            }
        }
        sources.web1.complete(media(kind = WEB, subjectName = "Example Series"))
        sources.web2.complete(media(kind = WEB, subjectName = "Example Series Dubbed", alliance = "线路1"))
        launchSelection(
            session, lastPlayed = PlayedWebLine(sources.web2.instance.mediaSourceId, "Example Series", "线路1"),
        )
        testScope().runCurrent()
        assertEquals(sources.web1.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `unfailed exact line is tried before failed higher tier exact lines`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 0 }
                val webD by web { tier = 2 }
            }
        }
        val mediaA = media(kind = WEB, subjectName = "Example Series", alliance = "线路1")
        val mediaB = media(kind = WEB, subjectName = "Example Series", alliance = "线路1")
        val mediaD = media(kind = WEB, subjectName = "Example Series", alliance = "线路1")
        sources.webA.complete(mediaA)
        sources.webB.complete(mediaB)
        sources.webD.complete(mediaD)
        val failedLines = setOf(
            PlayedWebLine(sources.webA.instance.mediaSourceId, "Example Series", "线路1"),
            PlayedWebLine(sources.webB.instance.mediaSourceId, "Example Series", "线路1"),
        )
        launchSelection(session, failedLines = failedLines)
        testScope().runCurrent()
        assertEquals(sources.webD.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `failed line waits until last stage while pending sources exist then selects at 15 seconds`() =
        runFetchMediaSelectorTestSuite {
            initWeb()
            val (_, session, sources) = configureFetchSession {
                object {
                    val webA by web { tier = 0 }
                    val pending by web { tier = 1 }
                }
            }
            sources.webA.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
            val failed = setOf(PlayedWebLine(sources.webA.instance.mediaSourceId, "Example Series", "线路1"))
            val job = launchSelection(session, failedLines = failed)
            testScope().runCurrent()
            assertNull(selector.selected.value)

            testScope().advanceTimeBy(14.seconds)
            testScope().runCurrent()
            assertNull(selector.selected.value)

            testScope().advanceTimeBy(1.seconds)
            testScope().runCurrent()
            assertEquals(sources.webA.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
            assertTrue(job.isCompleted)
        }

    @Test
    fun `every line failed and all sources settled selects one immediately`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webB by web { tier = 1 }
            }
        }
        sources.webA.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        sources.webB.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        val failed = setOf(
            PlayedWebLine(sources.webA.instance.mediaSourceId, "Example Series", "线路1"),
            PlayedWebLine(sources.webB.instance.mediaSourceId, "Example Series", "线路1"),
        )
        val job = launchSelection(session, failedLines = failed)
        testScope().runCurrent()
        assertEquals(sources.webA.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `failed exact line is chosen ahead of unfailed fuzzy line`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webExact by web { tier = 2 }
                val webFuzzy by web { tier = 0 }
            }
        }
        sources.webExact.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        sources.webFuzzy.complete(media(kind = WEB, subjectName = "Example Series Special", alliance = "线路1"))
        val failed = setOf(PlayedWebLine(sources.webExact.instance.mediaSourceId, "Example Series", "线路1"))
        launchSelection(session, failedLines = failed)
        testScope().runCurrent()
        assertEquals(sources.webExact.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `only failed line left is still used`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
            }
        }
        sources.webA.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        val failed = setOf(PlayedWebLine(sources.webA.instance.mediaSourceId, "Example Series", "线路1"))
        launchSelection(session, failedLines = failed)
        testScope().runCurrent()
        assertEquals(sources.webA.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    @Test
    fun `failed preferred line is skipped in PREFERRED_SOURCE stage`() = runFetchMediaSelectorTestSuite {
        initWeb()
        val (_, session, sources) = configureFetchSession {
            object {
                val webA by web { tier = 0 }
                val webD by web { tier = 2 }
            }
        }
        sources.webA.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        sources.webD.complete(media(kind = WEB, subjectName = "Example Series", alliance = "线路1"))
        val failed = setOf(PlayedWebLine(sources.webA.instance.mediaSourceId, "Example Series", "线路1"))
        launchSelection(
            session,
            preferredSourceId = sources.webA.instance.mediaSourceId,
            failedLines = failed,
        )
        testScope().runCurrent()
        assertEquals(sources.webD.instance.mediaSourceId, selector.selected.value?.mediaSourceId)
    }

    private fun FetchMediaSelectorTestSuite.initWeb() {
        initSubject("Example Series")
        preferenceApi.savedUserPreference.value = MediaPreference.Any
        preferenceApi.mediaSelectorSettings.value = MediaSelectorSettings.AllVisible.copy(
            preferKind = WEB, preferSeasons = false, hideSingleEpisodeForCompleted = false,
        )
    }

    context(scope: TestScope)
    private fun FetchMediaSelectorTestSuite.launchSelection(
        session: MediaFetchSession,
        preferredSourceId: String? = null,
        lastPlayed: PlayedWebLine? = null,
        failedLines: Set<PlayedWebLine> = emptySet(),
        exactAfter: Duration = 5.seconds,
        fuzzyAfter: Duration = 15.seconds,
        fastSelect: Boolean = true,
    ): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        MediaAutoSelector(selector).select(session, MediaAutoSelector.Config(
            preferredSourceId = preferredSourceId,
            lastPlayed = lastPlayed,
            failedLines = failedLines,
            web = MediaAutoSelector.Web(
                sourceTiers = preferenceApi.sourceTiers!!,
                fastSelect = fastSelect,
                exactMatchAfter = exactAfter,
                fuzzyMatchAfter = fuzzyAfter,
            ),
        ))
    }

    context(scope: TestScope)
    private fun testScope(): TestScope = implicit()
}
