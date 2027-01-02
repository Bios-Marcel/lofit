package lofit

import android.content.res.AssetManager
import com.github.luben.zstd.Zstd
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import org.json.JSONArray

/** Independent, checksummed frames produced by scripts/prepare-voice-model.py. */
internal fun extractVoiceModel(assets: AssetManager, staging: File) {
    val index =
        assets.open("voice-time/model.json").bufferedReader().use { JSONArray(it.readText()) }
    val model =
        assets.openFd("voice-time/model.zst").use { asset ->
            FileInputStream(asset.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
            }
        }
    val frames = mutableListOf<VoiceFrame>()
    for (i in 0 until index.length()) {
        val entry = index.getJSONObject(i)
        val file = File(staging, entry.getString("path"))
        require(file.canonicalPath.startsWith(staging.canonicalPath + File.separator))
        file.parentFile!!.mkdirs()
        val stride = entry.getInt("stride")
        val sizes = entry.getJSONArray("frames")
        var offset = 0L
        for (j in 0 until sizes.length()) {
            val size = sizes.getInt(j)
            val frame = model.slice().apply { limit(size) }
            model.position(model.position() + size)
            val length = Zstd.getFrameContentSize(frame)
            require(length in 1L..6L * 1024 * 1024)
            frames.add(VoiceFrame(file, offset, frame, length.toInt(), stride))
            offset += length
        }
    }
    check(!model.hasRemaining())
    val workers = Executors.newFixedThreadPool(4)
    try {
        val jobs =
            frames
                .sortedByDescending { it.length }
                .map {
                    CompletableFuture.runAsync(it::extract, workers)
                }
        // Even on failure all writers must stop before the caller removes the staging directory.
        CompletableFuture.allOf(*jobs.toTypedArray()).join()
    } finally {
        workers.shutdown()
    }
}

private class VoiceFrame(
    val file: File,
    val offset: Long,
    val source: ByteBuffer,
    val length: Int,
    val stride: Int,
) {
    fun extract() {
        val data = ByteArray(length)
        check(Zstd.decompress(data, source) == length)
        RandomAccessFile(file, "rw").use { output ->
            output.seek(offset)
            output.write(if (stride == 1) data else unshuffle(data))
        }
    }

    // Interleave the byte planes of 32- and 64-bit weights, preserving an incomplete tail.
    private fun unshuffle(data: ByteArray): ByteArray {
        require(stride == 4 || stride == 8)
        val words = length / stride
        val result = ByteArray(length)
        for (lane in 0 until stride) {
            var dest = lane
            val start = lane * words
            for (i in start until start + words) {
                result[dest] = data[i]
                dest += stride
            }
        }
        val end = words * stride
        data.copyInto(result, end, end)
        return result
    }
}
