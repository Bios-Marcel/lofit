package lofit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import java.io.File

internal object Timelapse {
    private const val WIDTH = 720
    private const val HEIGHT = 960

    fun write(file: File, photos: List<ProgressPhoto>, fps: Int) {
        require(photos.size >= 2 && fps in 1..8)
        val format =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                )
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                encode(encoder, muxer, photos, fps)
                muxer.stop()
            } finally {
                muxer.release()
            }
        } finally {
            encoder.release()
        }
    }

    private fun encode(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        photos: List<ProgressPhoto>,
        fps: Int,
    ) {
        val frame = createBitmap(WIDTH, HEIGHT)
        val pixels = IntArray(WIDTH * HEIGHT)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var next = 0
        var lastProgress = SystemClock.elapsedRealtime()
        while (true) {
            check(SystemClock.elapsedRealtime() - lastProgress < 15_000) { "Video encoder stalled" }
            val input = if (next <= photos.size) encoder.dequeueInputBuffer(10_000) else -1
            if (input >= 0) {
                val time = next * 1_000_000L / fps
                if (next == photos.size) {
                    encoder.queueInputBuffer(
                        input,
                        0,
                        0,
                        time,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    )
                } else {
                    draw(photos[next], frame)
                    frame.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                    fillYuv(pixels, checkNotNull(encoder.getInputImage(input)))
                    encoder.queueInputBuffer(input, 0, WIDTH * HEIGHT * 3 / 2, time, 0)
                }
                next++
                lastProgress = SystemClock.elapsedRealtime()
            }
            val output = encoder.dequeueOutputBuffer(info, 10_000)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
            } else if (output >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    muxer.writeSampleData(
                        track,
                        checkNotNull(encoder.getOutputBuffer(output)),
                        info,
                    )
                }
                encoder.releaseOutputBuffer(output, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                lastProgress = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun draw(photo: ProgressPhoto, frame: Bitmap) {
        val bitmap = photo.decode(HEIGHT)
        try {
            val scale = maxOf(WIDTH.toFloat() / bitmap.width, HEIGHT.toFloat() / bitmap.height)
            val x = (WIDTH - bitmap.width * scale) / 2
            val y = (HEIGHT - bitmap.height * scale) / 2
            Canvas(frame)
                .drawBitmap(
                    bitmap,
                    null,
                    RectF(x, y, WIDTH - x, HEIGHT - y),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
        } finally {
            bitmap.recycle()
        }
    }

    // Limited-range BT.601. The codec may expose separate or interleaved chroma planes.
    private fun fillYuv(pixels: IntArray, image: Image) {
        val (y, u, v) = image.planes
        val luma = y.buffer
        val blue = u.buffer
        val red = v.buffer
        for (row in 0 until HEIGHT) {
            var yi = row * y.rowStride
            var ui = (row / 2) * u.rowStride
            var vi = (row / 2) * v.rowStride
            for (col in 0 until WIDTH) {
                val pixel = pixels[row * WIDTH + col]
                val r = (pixel shr 16) and 255
                val g = (pixel shr 8) and 255
                val b = pixel and 255
                luma.put(yi++, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                if (row % 2 == 0 && col % 2 == 0) {
                    blue.put(ui, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                    red.put(vi, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                    ui += u.pixelStride
                    vi += v.pixelStride
                }
            }
        }
    }
}
