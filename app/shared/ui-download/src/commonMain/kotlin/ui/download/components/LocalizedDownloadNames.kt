/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.download.components

import androidx.compose.runtime.Composable
import me.him188.ani.app.ui.foundation.localizedTitle

/**
 * 下载行的条目显示名: 按界面语言与「显示原名」设置, 在 [DownloadItem.subjectName] 与
 * [DownloadItem.subjectNameOriginal] 中选择.
 */
@Composable
fun DownloadItem.localizedSubjectName(): String =
    localizedTitle(subjectName, subjectNameOriginal ?: subjectName)

/**
 * 下载行的剧集显示名: 按界面语言与「显示原名」设置, 在 [DownloadItem.displayName] 与
 * [DownloadItem.displayNameOriginal] 中选择.
 */
@Composable
fun DownloadItem.localizedDisplayName(): String =
    localizedTitle(displayName, displayNameOriginal ?: displayName)

/**
 * 下载管理页分组卡片的条目显示名: 缓存记录只保存了条目原名, 没有时用 [SubjectDownloadGroup.subjectName].
 */
@Composable
fun SubjectDownloadGroup.localizedSubjectName(): String =
    localizedTitle(subjectName, entries.firstOrNull()?.subjectNameOriginal ?: subjectName)
