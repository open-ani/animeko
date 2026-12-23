/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.main_screen_page_cache_management
import me.him188.ani.app.ui.lang.main_screen_page_collection
import me.him188.ani.app.ui.lang.main_screen_page_exploration
import me.him188.ani.app.ui.lang.playback_history_title
import org.jetbrains.compose.resources.stringResource

@Serializable
sealed class NavRoutes : NavKey {
    @Serializable
    data object EmailLoginStart : NavRoutes()

    @Serializable
    data object EmailLoginVerify : NavRoutes()

    @Serializable
    data class Main(
        val initialPage: MainScreenPage,
        val requestSearchFocus: Boolean = false,
    ) : NavRoutes()

    /**
     * 第三方账号登录 / 绑定页.
     *
     * @param provider 平台 ID, 见 `OAuthPlatform.id`
     */
    @Serializable
    data class OAuthAuthorize(val provider: String) : NavRoutes()

    /**
     * 扫描其他设备 (例如电视) 上的登录二维码.
     */
    @Serializable
    data object QrLoginScan : NavRoutes()

    /**
     * 确认为其他设备登录当前账号.
     *
     * @param requestId 扫码登录会话的 ID, 来自二维码或 `ani://qr-login` 链接
     */
    @Serializable
    data class QrLoginConfirm(val requestId: String) : NavRoutes()

    @Serializable
    data class Settings(
        /**
         * 如果指定了 [tab]，则直接跳转到指定的设置页. 在按返回时将回到上一页, 而不是设置页的导航 (list).
         *
         * 如果为 `null`, 则正常打开设置页的导航.
         */
        val tab: SettingsTab? = null,
    ) : NavRoutes()

    @Serializable
    data class SubjectSearch(
        val keyword: String? = null,
        val tags: List<String>? = null,
    ) : NavRoutes()

    @Serializable
    data class SubjectDetail(
        val subjectId: Int,
        val placeholder: SubjectDetailPlaceholder? = null,
    ) : NavRoutes()

    /**
     * 条目所在系列的关系图
     */
    @Serializable
    data class SubjectRelationGraph(
        val subjectId: Int,
    ) : NavRoutes()

    @Serializable
    data class PersonDetail(
        val personId: Int,
        val role: PersonDetailRole = PersonDetailRole.Staff,
    ) : NavRoutes()

    @Serializable
    data class CharacterDetail(
        val characterId: Int,
    ) : NavRoutes()

    @Serializable
    data class SubjectCaches(
        val subjectId: Int,
    ) : NavRoutes()

    @Serializable
    data class EpisodeDetail(
        val subjectId: Int,
        val episodeId: Int,
    ) : NavRoutes()

    @Serializable
    data class EditMediaSource(
        val factoryId: String,
        val mediaSourceInstanceId: String,
    ) : NavRoutes()

    @Serializable
    data object TorrentPeerSettings : NavRoutes()

    @Serializable
    data object Caches : NavRoutes()

    @Serializable
    data class CacheDetail(
        val cacheId: String,
    ) : NavRoutes()

    @Serializable
    data object Schedule : NavRoutes()

    @Serializable
    data object TrendingRanking : NavRoutes()

    @Serializable
    data object PlaybackHistory : NavRoutes()

    @Serializable
    data object PlaybackHistorySyncStatus : NavRoutes()

    /**
     * 合并收藏: 处理 Animeko 与 Bangumi 两侧的收藏冲突.
     */
    @Serializable
    data object BangumiMerge : NavRoutes()

    /**
     * 通知中心.
     */
    @Serializable
    data object Notifications : NavRoutes()

    /**
     * 单独打开的一条通知 (窄屏). 宽屏时通知详情显示在通知中心的右侧.
     *
     * @param notificationId 服务端的通知 ID
     */
    @Serializable
    data class NotificationDetail(val notificationId: String) : NavRoutes()

    /**
     * 公告列表.
     */
    @Serializable
    data object Announcements : NavRoutes()

    /**
     * 单独打开的一条公告 (窄屏). 宽屏时公告详情显示在公告列表的右侧.
     *
     * @param announcementId 服务端的公告 ID
     */
    @Serializable
    data class AnnouncementDetail(val announcementId: String) : NavRoutes()

    /**
     * 通知设置.
     */
    @Serializable
    data object NotificationSettings : NavRoutes()

    /**
     * 评论详情 (thread): 一条根评论及其全部回复, 整页展示.
     *
     * 只给手里没有评论列表的入口使用 (通知落地等). 播放页与人物页的评论列表在原地切换到 thread, 不走这个路由,
     * 这样视频继续播放, 评论 sheet 也不会被压住.
     *
     * @param commentId 根评论的稳定 id (`ani:<uuid>` / `bangumi:<id>`), 即评论列表响应里的 `id`
     * @param focusReplyId 加载后要定位并高亮的回复的稳定 id, 为 `null` 时停在根评论
     */
    @Serializable
    data class CommentThread(
        val target: CommentThreadTarget,
        val commentId: String,
        val focusReplyId: String? = null,
    ) : NavRoutes()
}

/**
 * 评论挂在哪个对象上, 决定 thread 走剧集还是人物/角色的评论接口.
 */
@Serializable
sealed class CommentThreadTarget {
    @Serializable
    data class Episode(val subjectId: Int, val episodeId: Int) : CommentThreadTarget()

    @Serializable
    data class Person(val personId: Int) : CommentThreadTarget()

    @Serializable
    data class Character(val characterId: Int) : CommentThreadTarget()
}

/** Explicit entry identity; a person's asynchronously loaded careers never change their route. */
@Serializable
enum class PersonDetailRole { VoiceActor, Staff }

@Serializable
data class SubjectDetailPlaceholder(
    val id: Int,
    val name: String = "",
    val nameCN: String = "",
    val coverUrl: String = "",
)

@Serializable
enum class MainScreenPage {
    Exploration,
    Collection,
    CacheManagement,
    PlaybackHistory,
    ;

    companion object {
        @Stable
        val visibleEntries get() = entries
    }
}

@Immutable
@Serializable
enum class SettingsTab {
    PROFILE,

    APPEARANCE,
    THEME,
    UPDATE,

    PLAYER,
    MEDIA_SOURCE,
    MEDIA_SELECTOR,
    SERVER,

    PROXY,
    BT,

    //    CACHE, // 自动缓存, 4.10 删除
    STORAGE,

    SETTINGS_BACKUP,

    ABOUT,
    LOG,
    DEBUG,
    ;

    companion object {
        /**
         * 在 PC 上右侧默认显示的 tab.
         */
        val Default = APPEARANCE
    }
}

@Stable
fun MainScreenPage.getIcon() = when (this) {
    MainScreenPage.Exploration -> Icons.Rounded.TravelExplore
    MainScreenPage.Collection -> Icons.Rounded.Star
    MainScreenPage.CacheManagement -> Icons.Rounded.DownloadDone
    MainScreenPage.PlaybackHistory -> Icons.Rounded.History
}

@Stable
@Composable
fun MainScreenPage.getText(): String = when (this) {
    MainScreenPage.Exploration -> stringResource(Lang.main_screen_page_exploration)
    MainScreenPage.Collection -> stringResource(Lang.main_screen_page_collection)
    MainScreenPage.CacheManagement -> stringResource(Lang.main_screen_page_cache_management)
    MainScreenPage.PlaybackHistory -> stringResource(Lang.playback_history_title)
}
