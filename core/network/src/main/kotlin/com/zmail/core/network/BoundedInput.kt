package com.zmail.core.network

import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.IOException
import java.io.InputStream

/** Check actual bytes, including chunked and transparently decompressed responses. */
private fun BufferedSource.checkBudget(limit: Long) {
    require(limit in 1L..Int.MAX_VALUE.toLong())
    if (request(limit + 1L)) throw IOException("数据超过大小限制（${limit / 1024} KiB）")
}

fun BufferedSource.readBoundedUtf8(limit: Long): String {
    checkBudget(limit)
    return readUtf8().removePrefix("\uFEFF")
}

/** The caller retains ownership of the stream. */
fun InputStream.readBoundedBytes(limit: Long): ByteArray {
    val input = source().buffer()
    input.checkBudget(limit)
    return input.readByteArray()
}
