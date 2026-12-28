/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.datasources.api.source

import kotlinx.serialization.Serializable

/**
 * 条目在数据源站点上使用的名字, 以及能搜到它们的关键词.
 *
 * 站点给条目起的名字未必是条目服务 (Bangumi) 收录的任何一个名字: 译名不同 ("猗窝座再袭" 与 "猗窝座再来"),
 * 标记词的位置不同 ("剧场版 链锯人 蕾塞篇" 与 "链锯人 剧场版：蕾塞篇"), 或者干脆没有独立页面, OVA 列在正篇页面的末尾.
 * 这些对应关系从名字推不出来, 由服务端按条目下发: 它们是在真实站点上核实过的.
 *
 * 数据与具体站点无关: 同一个名字在多数站点上通用, 某个站点用了别的名字时照常走按条目名搜索的流程.
 */
@Serializable
data class SubjectSourceNames(
    /**
     * 能在站点上搜到 [names] 的关键词, 按优先级排列. 原样用于搜索, 不做取首词等处理.
     */
    val searchKeywords: List<String> = emptyList(),
    val names: List<SourceName> = emptyList(),
) {
    val isEmpty: Boolean get() = searchKeywords.isEmpty() && names.isEmpty()

    @Serializable
    data class SourceName(
        /**
         * 站点上的条目名.
         */
        val name: String,
        /**
         * `null` 表示这个页面专属于本条目, 页面上的集号与条目的一致.
         *
         * 否则页面与其他条目共用 (例如正篇页面末尾的 "OVA01" 至 "OVA06" 才是本条目), 只有列出的剧集属于本条目,
         * 页面上其余的集属于别的条目.
         */
        val episodes: List<EpisodeMapping>? = null,
    )

    @Serializable
    data class EpisodeMapping(
        /**
         * 条目服务 (Bangumi) 的剧集 ID.
         *
         * @see MediaFetchRequest.Episode.episodeId
         */
        val episodeId: String,
        /**
         * 这一集在站点页面上的集号或剧集名 ("OVA1", "27", "前篇"), 任一对上即可.
         */
        val sorts: List<String>,
    )
}
