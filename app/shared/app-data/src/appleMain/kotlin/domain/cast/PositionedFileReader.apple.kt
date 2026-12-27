/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.io.IOException
import platform.posix.O_RDONLY
import platform.posix.errno
import platform.posix.fstat
import platform.posix.open
import platform.posix.pread
import platform.posix.stat

/**
 * 基于 `pread`. 关闭时若还有读取在进行, 文件描述符留到它们结束后才关:
 * 描述符的编号一经关闭就可能被别的文件或 socket 复用, 仍在进行的读取会读到不相干的东西.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual class PositionedFileReader actual constructor(path: String) : AutoCloseable {
    private val descriptor: Int = open(path, O_RDONLY).also {
        if (it < 0) throw IOException("Cannot open $path: errno $errno")
    }

    actual val size: Long = memScoped {
        val status = alloc<stat>()
        if (fstat(descriptor, status.ptr) != 0) {
            val error = errno
            platform.posix.close(descriptor)
            throw IOException("Cannot stat $path: errno $error")
        }
        status.st_size
    }

    private val lock = SynchronizedObject()
    private var activeReads = 0
    private var closed = false

    actual fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        synchronized(lock) {
            if (closed) throw IOException("The file is closed")
            activeReads++
        }
        var error = 0
        val count = try {
            buffer.usePinned { pread(descriptor, it.addressOf(offset), length.convert(), position) }
                .also { if (it < 0) error = errno }
        } finally {
            synchronized(lock) {
                if (--activeReads == 0 && closed) platform.posix.close(descriptor)
            }
        }
        return when {
            count > 0 -> count.toInt()
            count == 0L -> -1
            else -> throw IOException("Failed to read at $position: errno $error")
        }
    }

    actual override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            if (activeReads == 0) platform.posix.close(descriptor)
        }
    }
}
