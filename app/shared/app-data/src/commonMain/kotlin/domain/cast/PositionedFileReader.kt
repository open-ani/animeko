/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

/**
 * 按位置读取一个本地文件. 每次读取自带位置, 不共享文件指针, 可以从多个线程同时调用.
 *
 * @param path 文件的绝对路径.
 * @throws kotlinx.io.IOException 打不开文件
 */
internal expect class PositionedFileReader(path: String) : AutoCloseable {
    val size: Long

    /**
     * 从 [position] 起读最多 [length] 个字节到 [buffer] 的 [offset] 处.
     *
     * @return 读到的字节数; [position] 已在文件末尾时为 -1.
     */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int

    override fun close()
}
