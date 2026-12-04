// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import app.multicord.MulticordApp
import java.io.File

/**
 * Debug builds only: the car's screen (CarDisplay) on an off-screen surface, without Android Auto, so the pages
 * on it can be tried over adb and the WebView debug socket. Each command is a broadcast's action:
 *
 *     adb shell am broadcast -n app.multicord.debug/app.multicord.car.CarTestReceiver -a start [--ei width 1190 --ei height 700 --ei dpi 160]
 *     ... -a click --ef x 300 --ef y 200     ... -a scroll --ef dx 0 --ef dy 40     ... -a fling --ef vx 0 --ef vy -2000
 *     ... -a again       (a new display on the same surface)     ... -a shot   (the last frame, as files/car-shot.png)     ... -a stop
 */
class CarTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MulticordApp
        when (intent.action) {
            "start" -> {
                stop()
                val hub = app.hubIfSupported() ?: return
                val width = intent.getIntExtra("width", 1190)
                val height = intent.getIntExtra("height", 700)
                val thread = HandlerThread("car-test").also { it.start() }
                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
                reader.setOnImageAvailableListener({ r ->
                    val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    synchronized(lock) {
                        latest?.close()
                        latest = image
                    }
                }, Handler(thread.looper))
                session = Session(thread, reader, CarDisplay(app, hub, reader.surface, width, height, intent.getIntExtra("dpi", 160), { false }) { _, done -> done(emptySet()) })
                Log.i(TAG, "[car test] started at ${width}x$height")
            }
            // A new display on the same surface, as Android Auto may hand it again.
            "again" -> session?.let { s ->
                s.display.release()
                val hub = app.hubIfSupported() ?: return
                session = Session(s.thread, s.reader, CarDisplay(app, hub, s.reader.surface, s.reader.width, s.reader.height, intent.getIntExtra("dpi", 160), { false }) { _, done -> done(emptySet()) })
            }
            "click" -> session?.display?.click(intent.getFloatExtra("x", 0f), intent.getFloatExtra("y", 0f))
            "scroll" -> session?.display?.scroll(intent.getFloatExtra("dx", 0f), intent.getFloatExtra("dy", 0f))
            "fling" -> session?.display?.fling(intent.getFloatExtra("vx", 0f), intent.getFloatExtra("vy", 0f))
            "shot" -> synchronized(lock) {
                val image = latest ?: return
                val file = File(app.filesDir, "car-shot.png")
                file.outputStream().use { bitmap(image).compress(Bitmap.CompressFormat.PNG, 100, it) }
                Log.i(TAG, "[car test] frame in ${file.path}")
            }
            "stop" -> stop()
        }
    }

    private class Session(val thread: HandlerThread, val reader: ImageReader, var display: CarDisplay)

    private companion object {
        const val TAG = "Multicord"
        val lock = Any()
        var session: Session? = null
        var latest: Image? = null

        fun stop() {
            val s = session ?: return
            session = null
            s.display.release()
            synchronized(lock) {
                latest?.close()
                latest = null
            }
            s.reader.close()
            s.thread.quitSafely()
        }

        fun bitmap(image: Image): Bitmap {
            val plane = image.planes[0]
            val rowWidth = plane.rowStride / plane.pixelStride
            val full = Bitmap.createBitmap(rowWidth, image.height, Bitmap.Config.ARGB_8888)
            plane.buffer.rewind()
            full.copyPixelsFromBuffer(plane.buffer)
            return Bitmap.createBitmap(full, 0, 0, image.width, image.height)
        }
    }
}
