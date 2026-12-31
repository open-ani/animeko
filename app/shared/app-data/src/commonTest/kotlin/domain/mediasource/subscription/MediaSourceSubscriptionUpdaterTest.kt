/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource.subscription

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import me.him188.ani.app.data.models.ApiFailure
import me.him188.ani.app.data.persistent.MemoryDataStore
import me.him188.ani.app.data.repository.RepositoryNetworkException
import me.him188.ani.app.data.repository.media.MediaSourceSubscriptionRepository
import me.him188.ani.app.data.repository.media.MediaSourceSubscriptionsSaveData
import me.him188.ani.app.domain.media.fetch.MediaFetcher
import me.him188.ani.app.domain.media.fetch.MediaSourceManager
import me.him188.ani.app.domain.media.selector.MediaSelectorSourceTiers
import me.him188.ani.app.domain.mediasource.codec.MediaSourceCodecManager
import me.him188.ani.app.domain.mediasource.instance.MediaSourceInstance
import me.him188.ani.app.domain.mediasource.instance.MediaSourceSave
import me.him188.ani.datasources.api.matcher.MediaSourceWebVideoMatcherLoader
import me.him188.ani.datasources.api.source.FactoryId
import me.him188.ani.datasources.api.source.MediaSourceConfig
import me.him188.ani.datasources.api.source.MediaSourceFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 用虚拟时间运行 [MediaSourceSubscriptionUpdater.updatePeriodically], 检查每次请求订阅的时间.
 *
 * 重点覆盖 "启动头几秒设备网络还没就绪导致订阅更新失败" 之后的恢复: 失败后应当很快重试,
 * 而不是按正常的 [MediaSourceSubscription.updatePeriod] (默认 1 小时) 等待.
 */
class MediaSourceSubscriptionUpdaterTest {
    /**
     * 每次请求的订阅 ID 和请求时的虚拟时间 (从测试开始算)
     */
    private val requests = mutableListOf<Pair<String, Duration>>()

    private fun requestTimes(subscriptionId: String = "a") =
        requests.filter { it.first == subscriptionId }.map { it.second }

    /**
     * 每次读取当前时间时的虚拟时间. 每轮检查都会读取, 去重后就是后台循环醒来的时间
     */
    private val clockReads = mutableListOf<Duration>()

    private fun wakeUpTimes() = clockReads.distinct()

    private fun List<Duration>.gaps() = zipWithNext { a, b -> b - a }

    @Test
    fun `failed update is retried within seconds`() = runTest {
        val repository = startUpdating { _, attempt -> if (attempt == 0) offline() else ok() }
        advanceTimeBy(10.minutes)

        assertEquals(listOf(0.seconds, 15.seconds), requestTimes())
        assertEquals(0, repository.flow.first().single().lastUpdated?.mediaSourceCount) // 第二次成功了
    }

    @Test
    fun `retry delay grows and is capped`() = runTest {
        startUpdating { _, _ -> offline() }
        advanceTimeBy(2.hours)

        assertEquals(
            listOf(15.seconds, 30.seconds, 1.minutes, 5.minutes) + List(7) { 15.minutes },
            requestTimes().gaps(),
        )
    }

    @Test
    fun `successful update resets the backoff`() = runTest {
        // 前三次失败, 第四次成功, 一小时后再次到期时又失败
        startUpdating { _, attempt -> if (attempt == 3) ok() else offline() }
        advanceTimeBy(2.hours)

        assertEquals(
            listOf(15.seconds, 30.seconds, 1.minutes, 1.hours, 15.seconds, 30.seconds),
            requestTimes().gaps().take(6),
        )
    }

    @Test
    fun `healthy subscription is updated once per update period`() = runTest {
        startUpdating { _, _ -> ok() }
        advanceTimeBy(3.hours + 1.seconds)

        assertEquals(listOf(0.hours, 1.hours, 2.hours, 3.hours), requestTimes())
    }

    @Test
    fun `healthy subscription is updated on time while another one keeps failing`() = runTest {
        startUpdating(listOf(subscription("a"), subscription("b"))) { id, _ -> if (id == "a") offline() else ok() }
        advanceTimeBy(2.hours + 1.seconds)

        val a = requestTimes("a")
        assertEquals(listOf(15.seconds, 30.seconds, 1.minutes, 5.minutes, 15.minutes), a.gaps().take(5), "a: $a")
        assertTrue(a.gaps().all { it <= 15.minutes }, "a: $a") // 一直按退避重试
        // 不提前, 也不等到下一次退避才更新
        assertEquals(listOf(0.hours, 1.hours, 2.hours), requestTimes("b"))
    }

    @Test
    fun `healthy subscription stays on its update period while another one fails and recovers`() = runTest {
        // b 前 7 次失败, 约 52 分钟后恢复. 每次请求耗时 1 秒, 跟实际请求一样需要时间
        startUpdating(listOf(subscription("a"), subscription("b")), requestDuration = 1.seconds) { id, attempt ->
            if (id == "b" && attempt < 7) offline() else ok()
        }
        advanceTimeBy(3.hours + 1.minutes)

        val a = requestTimes("a")
        val b = requestTimes("b")
        assertEquals(4, a.size, "a: $a, b: $b")
        assertTrue(a.gaps().all { it in 1.hours..1.hours + 10.seconds }, "a: $a, b: $b")
        // b 恢复后也按更新周期更新
        assertEquals(10, b.size, "a: $a, b: $b")
        assertTrue(b.drop(7).gaps().all { it in 1.hours..1.hours + 10.seconds }, "a: $a, b: $b")
    }

    @Test
    fun `healthy subscription updated by a previous run is updated when its period ends`() = runTest {
        // 上次运行时 40 分钟前更新成功, 还有 20 分钟到期
        val updated = subscription("a").copy(
            lastUpdated = MediaSourceSubscription.LastUpdated(
                timeMillis = START_TIME_MILLIS - 40.minutes.inWholeMilliseconds,
                mediaSourceCount = 0,
            ),
        )
        startUpdating(listOf(updated)) { _, _ -> ok() }
        advanceTimeBy(1.hours + 21.minutes)

        assertEquals(listOf(20.minutes, 1.hours + 20.minutes), requestTimes())
    }

    @Test
    fun `disabled subscription with an old failure does not keep the loop retrying`() = runTest {
        val disabled = subscription("b").copy(enabled = false, lastUpdated = failedOneMinuteAgo())
        startUpdating(listOf(subscription("a"), disabled)) { _, _ -> ok() }
        advanceTimeBy(2.hours + 1.seconds)

        assertEquals(listOf(0.hours, 1.hours, 2.hours), requestTimes("a"))
        assertEquals(emptyList<Duration>(), requestTimes("b"))
        assertEquals(listOf(0.hours, 1.hours, 2.hours), wakeUpTimes()) // 不按退避醒来
    }

    @Test
    fun `failure persisted by a previous run is retried right after start`() = runTest {
        // 上次运行时 1 分钟前更新失败. lastUpdated 是持久化的, 以前要再等 59 分钟
        val failed = subscription("a").copy(lastUpdated = failedOneMinuteAgo())
        startUpdating(listOf(failed)) { _, _ -> ok() }
        advanceTimeBy(1.seconds)

        assertEquals(listOf(0.seconds), requestTimes())
    }

    @Test
    fun `subscription requiring a newer app is not retried before its update period`() = runTest {
        startUpdating { _, _ -> throw UnsupportedSubscriptionSchemaException(schemaVersion = 99) }
        advanceTimeBy(1.hours + 1.seconds)

        assertEquals(listOf(0.hours, 1.hours), requestTimes())
    }

    @Test
    fun `no subscription does not throw`() = runTest {
        val updater = createUpdater(repositoryOf(emptyList())) { _, _ -> throw AssertionError("should not request") }
        assertEquals(1.hours, updater.updateAllOutdated())
    }

    private fun subscription(id: String) = MediaSourceSubscription(id, url = "https://localhost/$id.json")

    private fun failedOneMinuteAgo() = MediaSourceSubscription.LastUpdated(
        timeMillis = START_TIME_MILLIS - 1.minutes.inWholeMilliseconds,
        mediaSourceCount = null,
        error = MediaSourceSubscription.UpdateError("no network", ApiFailure.NetworkError),
    )

    private fun ok() = SubscriptionUpdateData(mediaSources = emptyList())

    private fun offline(): Nothing = throw RepositoryNetworkException("no network")

    private fun repositoryOf(subscriptions: List<MediaSourceSubscription>) = MediaSourceSubscriptionRepository(
        MemoryDataStore(MediaSourceSubscriptionsSaveData(subscriptions, version = 1)),
    )

    /**
     * @param requestDuration 每次请求耗时多少虚拟时间
     * @param respond 处理第 `attempt` 次 (从 0 开始) 对 `subscriptionId` 的请求, 抛出异常表示失败
     */
    private fun TestScope.createUpdater(
        repository: MediaSourceSubscriptionRepository,
        requestDuration: Duration = Duration.ZERO,
        respond: (subscriptionId: String, attempt: Int) -> SubscriptionUpdateData,
    ): MediaSourceSubscriptionUpdater {
        return MediaSourceSubscriptionUpdater(
            subscriptions = repository,
            mediaSourceManager = NoopMediaSourceManager,
            codecManager = MediaSourceCodecManager(),
            requester = { subscription ->
                val id = subscription.subscriptionId
                val attempt = requests.count { it.first == id }
                requests += id to testScheduler.currentTime.milliseconds
                delay(requestDuration)
                respond(id, attempt)
            },
            getCurrentTimeMillis = {
                clockReads += testScheduler.currentTime.milliseconds
                START_TIME_MILLIS + testScheduler.currentTime
            },
        )
    }

    private fun TestScope.startUpdating(
        subscriptions: List<MediaSourceSubscription> = listOf(subscription("a")),
        requestDuration: Duration = Duration.ZERO,
        respond: (subscriptionId: String, attempt: Int) -> SubscriptionUpdateData,
    ): MediaSourceSubscriptionRepository {
        val repository = repositoryOf(subscriptions)
        val updater = createUpdater(repository, requestDuration, respond)
        backgroundScope.launch { updater.updatePeriodically() }
        return repository
    }

    private companion object {
        const val START_TIME_MILLIS = 1_767_000_000_000L
    }
}

/**
 * 测试只走 "请求订阅" 这一步, 不涉及数据源实例管理.
 */
private object NoopMediaSourceManager : MediaSourceManager {
    override val allInstances: Flow<List<MediaSourceInstance>> get() = flowOf(emptyList())
    override val allFactories: List<MediaSourceFactory> get() = emptyList()
    override val allFactoryIds: List<FactoryId> get() = emptyList()
    override val mediaFetcher: Flow<MediaFetcher> get() = throw UnsupportedOperationException()
    override val webVideoMatcherLoader: MediaSourceWebVideoMatcherLoader
        get() = throw UnsupportedOperationException()

    override fun instanceConfigFlow(instanceId: String): Flow<MediaSourceConfig?> = flowOf(null)
    override suspend fun addInstance(
        instanceId: String,
        mediaSourceId: String,
        factoryId: FactoryId,
        config: MediaSourceConfig
    ) = Unit

    override suspend fun getListBySubscriptionId(subscriptionId: String): List<MediaSourceSave> = emptyList()
    override suspend fun partiallyReorderInstances(instanceIds: List<String>) = Unit
    override suspend fun updateConfig(instanceId: String, config: MediaSourceConfig): Boolean = true
    override suspend fun setEnabled(instanceId: String, enabled: Boolean) = Unit
    override suspend fun removeInstance(instanceId: String) = Unit
    override fun mediaSourceTiersFlow(): Flow<MediaSelectorSourceTiers> =
        flowOf(MediaSelectorSourceTiers.Empty)
}
