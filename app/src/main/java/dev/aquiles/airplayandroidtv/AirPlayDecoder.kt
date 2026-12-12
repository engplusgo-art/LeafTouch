package dev.aquiles.airplayandroidtv

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

class AirPlayDecoder(private val surface: Surface) {

    private var codec: MediaCodec? = null
    private var configured = false

    @Synchronized
    fun onVideoData(
        data: ByteArray,
        isH265: Boolean,
        remoteNtpNs: Long,
        onDimensions: (width: Int, height: Int) -> Unit = { _, _ -> }
    ) {
        if (!configured) {
            tryConfigureFromAnnexB(data, isH265, onDimensions)
        }
        if (configured) feedAnnexB(data, remoteNtpNs)
    }

    private fun tryConfigureFromAnnexB(
        data: ByteArray,
        isH265: Boolean,
        onDimensions: (width: Int, height: Int) -> Unit
    ) {
        val nals = splitAnnexB(data)

        var sps: ByteArray? = null
        var pps: ByteArray? = null

        for (nal in nals) {
            if (nal.isEmpty()) continue
            val nalType = nal[0].toInt() and 0x1F
            when (nalType) {
                7 -> sps = nal
                8 -> pps = nal
            }
        }

        if (!isH265 && (sps == null || pps == null)) return

        val parsed = if (!isH265 && sps != null) parseSpsResolution(sps) else null
        val width = parsed?.first ?: 1920
        val height = parsed?.second ?: 1080
        val mime = if (isH265) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val fmt = MediaFormat.createVideoFormat(mime, width, height)

        if (!isH265 && sps != null && pps != null) {
            val startCode = byteArrayOf(0, 0, 0, 1)
            fmt.setByteBuffer("csd-0", ByteBuffer.wrap(startCode + sps))
            fmt.setByteBuffer("csd-1", ByteBuffer.wrap(startCode + pps))
        }

        try {
            codec = MediaCodec.createDecoderByType(mime).also {
                it.configure(fmt, surface, null, 0)
                it.start()
            }
            configured = true
            onDimensions(width, height)
            Log.i(TAG, "MediaCodec configured: ${if (isH265) "H.265" else "H.264"} ${width}x$height")
        } catch (e: Exception) {
            Log.e(TAG, "MediaCodec configure failed", e)
        }
    }

    private fun parseSpsResolution(sps: ByteArray): Pair<Int, Int>? {
        if (sps.size < 4) return null
        return try {
            val reader = SpsBitReader(sps, startOffset = 1)
            val profileIdc = reader.readBits(8)
            reader.readBits(8)
            reader.readBits(8)
            reader.readUe()

            val highProfiles = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)
            if (profileIdc in highProfiles) {
                val chromaFormatIdc = reader.readUe()
                if (chromaFormatIdc == 3) reader.readBits(1)
                reader.readUe()
                reader.readUe()
                reader.readBits(1)
                if (reader.readBits(1) == 1) {
                    val count = if (chromaFormatIdc != 3) 8 else 12
                    repeat(count) {
                        if (reader.readBits(1) == 1) reader.skipScalingList(if (it < 6) 16 else 64)
                    }
                }
            }

            reader.readUe()
            when (reader.readUe()) {
                0 -> reader.readUe()
                1 -> {
                    reader.readBits(1)
                    reader.readSe()
                    reader.readSe()
                    repeat(reader.readUe()) { reader.readSe() }
                }
            }

            reader.readUe()
            reader.readBits(1)
            val picWidthInMbsMinus1 = reader.readUe()
            val picHeightInMapUnitsMinus1 = reader.readUe()
            val frameMbsOnlyFlag = reader.readBits(1)
            if (frameMbsOnlyFlag == 0) reader.readBits(1)
            reader.readBits(1)

            var cropLeft = 0
            var cropRight = 0
            var cropTop = 0
            var cropBottom = 0
            if (reader.readBits(1) == 1) {
                cropLeft = reader.readUe()
                cropRight = reader.readUe()
                cropTop = reader.readUe()
                cropBottom = reader.readUe()
            }

            val width = (picWidthInMbsMinus1 + 1) * 16 - (cropLeft + cropRight) * 2
            val height = (picHeightInMapUnitsMinus1 + 1) * 16 * (2 - frameMbsOnlyFlag) -
                (cropTop + cropBottom) * 2
            if (width <= 0 || height <= 0) null else width to height
        } catch (_: Exception) {
            null
        }
    }

    private class SpsBitReader(private val data: ByteArray, startOffset: Int) {
        private var bytePos = startOffset
        private var bitPos = 7

        fun readBit(): Int {
            val bit = (data[bytePos].toInt() ushr bitPos) and 1
            if (--bitPos < 0) {
                bitPos = 7
                bytePos++
            }
            return bit
        }

        fun readBits(n: Int): Int {
            var result = 0
            repeat(n) { result = (result shl 1) or readBit() }
            return result
        }

        fun readUe(): Int {
            var leadingZeros = 0
            while (readBit() == 0) leadingZeros++
            return if (leadingZeros == 0) 0 else (1 shl leadingZeros) - 1 + readBits(leadingZeros)
        }

        fun readSe(): Int {
            val k = readUe()
            return if (k == 0) 0 else if (k % 2 == 1) (k + 1) / 2 else -(k / 2)
        }

        fun skipScalingList(size: Int) {
            var lastScale = 8
            var nextScale = 8
            repeat(size) {
                if (nextScale != 0) {
                    val deltaScale = readSe()
                    nextScale = (lastScale + deltaScale + 256) % 256
                }
                lastScale = if (nextScale == 0) lastScale else nextScale
            }
        }
    }

    // Split Annex B stream into NAL units (without start codes)
    private fun splitAnnexB(data: ByteArray): List<ByteArray> {
        val nals = mutableListOf<ByteArray>()
        var start = -1
        var i = 0
        while (i <= data.size - 3) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    if (start >= 0) nals.add(data.copyOfRange(start, i))
                    start = i + 4; i += 4; continue
                } else if (data[i + 2] == 1.toByte()) {
                    if (start >= 0) nals.add(data.copyOfRange(start, i))
                    start = i + 3; i += 3; continue
                }
            }
            i++
        }
        if (start >= 0 && start < data.size) nals.add(data.copyOfRange(start, data.size))
        return nals
    }

    private fun feedAnnexB(data: ByteArray, remoteNtpNs: Long) {
        val c = codec ?: return
        val presentationTimeUs = if (remoteNtpNs > 0L) remoteNtpNs / 1_000L else System.nanoTime() / 1_000L

        var inputIndex = c.dequeueInputBuffer(INPUT_TIMEOUT_US)
        if (inputIndex < 0) {
            drainVideoOutputs(c)
            inputIndex = c.dequeueInputBuffer(INPUT_TIMEOUT_US)
        }
        if (inputIndex < 0) return

        val buf = c.getInputBuffer(inputIndex) ?: return
        buf.clear()
        val len = minOf(data.size, buf.remaining())
        buf.put(data, 0, len)
        c.queueInputBuffer(inputIndex, 0, len, presentationTimeUs, 0)
        drainVideoOutputs(c)
    }

    private fun drainVideoOutputs(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val outputIndex = codec.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> {
                    if (outputIndex >= 0) {
                        if (info.size > 0) {
                            val playAtNs = AvSync.mapToLocalPlaybackNs(info.presentationTimeUs * 1_000L)
                            if (playAtNs <= System.nanoTime()) {
                                codec.releaseOutputBuffer(outputIndex, true)
                            } else {
                                codec.releaseOutputBuffer(outputIndex, playAtNs)
                            }
                        } else {
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        configured = false
    }

    companion object {
        private const val TAG = "AirPlayDecoder"
        private const val INPUT_TIMEOUT_US = 5_000L
    }
}
