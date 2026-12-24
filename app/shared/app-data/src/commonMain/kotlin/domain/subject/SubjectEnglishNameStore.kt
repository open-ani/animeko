/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.subject

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 按需为列表接口补全条目的英文显示名.
 *
 * 趋势、推荐与搜索接口只下发中文名与原名, 没有别名字段. 本类按 subjectId 请求条目详情,
 * 读取 Bangumi 别名里的英文名, 没有时使用原名; 结果在进程内缓存, 同一进程内每个条目只请求一次.
 * 只为英文界面使用, 中文界面不应发起请求.
 *
 * @param loadDisplayName 读取一个条目的英文显示名, 失败返回 `null`.
 * @param maxConcurrentRequests 同时进行的详情请求数量.
 */
class SubjectEnglishNameStore(
    private val scope: CoroutineScope,
    private val loadDisplayName: suspend (subjectId: Int) -> String?,
    maxConcurrentRequests: Int = 3,
) {
    private val _names = MutableStateFlow(emptyMap<Int, String>())

    /** subjectId 到英文显示名的映射. 没有结果 (请求中或失败) 的条目不出现. */
    val names: StateFlow<Map<Int, String>> = _names.asStateFlow()

    private val mutex = Mutex()
    private val requested = mutableSetOf<Int>()
    private val semaphore = Semaphore(maxConcurrentRequests)

    /**
     * 请求这些条目的英文显示名.
     *
     * 已请求过的条目不重复请求; 请求失败静默忽略, 界面继续使用原有的显示名.
     */
    fun request(subjectIds: Collection<Int>) {
        if (subjectIds.isEmpty()) return
        scope.launch {
            val newIds = mutex.withLock {
                subjectIds.filter { it > 0 && requested.add(it) }
            }
            for (id in newIds) {
                launch {
                    semaphore.withPermit { load(id) }
                }
            }
        }
    }

    private suspend fun load(subjectId: Int) {
        val name = runCatching { loadDisplayName(subjectId) }.getOrNull() ?: return
        if (name.isBlank()) return
        _names.update { it + (subjectId to name) }
    }
}
