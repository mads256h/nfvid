package io.github.mads256h.nfvid.player

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Reads [upstream] in chunks of up to [BUFFER_SIZE] bytes and hands them out
 * from memory. Extractors read a few bytes at a time while parsing headers
 * and indexes (a Matroska Cues element is mostly 1-8 byte reads); each read
 * that reaches the HTTP data source also notifies its transfer listeners,
 * which made parsing a large index far slower than downloading it.
 * Tells [transfers] how long each read of [upstream] took.
 */
@OptIn(UnstableApi::class)
class BufferedDataSource(private val upstream: DataSource, private val transfers: TransferMonitor) : DataSource {
    private val buffer = ByteArray(BUFFER_SIZE)
    private var position = 0
    private var limit = 0

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        position = 0
        limit = 0
        return upstream.open(dataSpec)
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == limit) {
            // Large reads (media samples) go straight through.
            if (length >= BUFFER_SIZE) return readUpstream(target, offset, length)
            val read = readUpstream(buffer, 0, BUFFER_SIZE)
            if (read == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
            position = 0
            limit = read
        }
        val count = minOf(length, limit - position)
        System.arraycopy(buffer, position, target, offset, count)
        position += count
        return count
    }

    private fun readUpstream(target: ByteArray, offset: Int, length: Int): Int {
        val start = SystemClock.elapsedRealtimeNanos()
        val read = upstream.read(target, offset, length)
        if (read > 0) transfers.onRead(read, start, SystemClock.elapsedRealtimeNanos())
        return read
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        position = 0
        limit = 0
        upstream.close()
    }

    /** Wraps the data sources of [upstream]. */
    class Factory(private val upstream: DataSource.Factory, private val transfers: TransferMonitor) : DataSource.Factory {
        override fun createDataSource(): DataSource = BufferedDataSource(upstream.createDataSource(), transfers)
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
