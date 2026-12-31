package com.telegramtv.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.media3.ui.PlayerView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Wortbilder: saves the current video frame + subtitle to Behnam's server,
 * where he sees them in the Wortbilder gallery / flashcards on his phone.
 */
object Wortbilder {
    private const val UPLOAD_URL = "https://mymycamdvr.camdvr.org:8443/vocab/upload"
    private const val UPLOAD_TOKEN = "fda914c4895c1e96c56dcb1025136d43e54c4d3623edb92c"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun captureAndUpload(
        playerView: PlayerView,
        subtitle: String,
        title: String,
        positionMs: Long,
        durationMs: Long,
        onResult: (Boolean) -> Unit
    ) {
        val surface = findSurfaceView(playerView)
        if (surface == null || surface.width <= 0 || surface.height <= 0) {
            onResult(false)
            return
        }
        val bitmap = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(
                surface,
                bitmap,
                { result ->
                    if (result != PixelCopy.SUCCESS) {
                        onResult(false)
                    } else {
                        Thread {
                            val ok = try {
                                val scaled = scaleDown(bitmap, 1280)
                                if (subtitle.isNotBlank()) drawSubtitle(scaled, subtitle)
                                upload(scaled, subtitle, title, positionMs, durationMs)
                            } catch (e: Exception) {
                                false
                            }
                            Handler(Looper.getMainLooper()).post { onResult(ok) }
                        }.start()
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (e: Exception) {
            onResult(false)
        }
    }

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findSurfaceView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun scaleDown(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val height = (bitmap.height.toLong() * maxWidth / bitmap.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
    }

    private fun drawSubtitle(bitmap: Bitmap, subtitle: String) {
        val canvas = Canvas(bitmap)
        val textSize = (bitmap.width / 26f).coerceIn(20f, 54f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            textAlign = Paint.Align.CENTER
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        val lines = wrap(subtitle.replace("\n", " "), paint, bitmap.width * 0.92f)
        val lineHeight = textSize * 1.25f
        val boxHeight = lineHeight * lines.size + textSize * 0.7f
        val bg = Paint().apply { color = Color.argb(150, 0, 0, 0) }
        canvas.drawRect(0f, bitmap.height - boxHeight, bitmap.width.toFloat(), bitmap.height.toFloat(), bg)
        var y = bitmap.height - boxHeight + lineHeight
        for (line in lines) {
            canvas.drawText(line, bitmap.width / 2f, y, paint)
            y += lineHeight
        }
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        for (word in text.split(" ")) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines.add(current)
                current = word
            }
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines.take(3)
    }

    private fun upload(
        bitmap: Bitmap,
        subtitle: String,
        title: String,
        positionMs: Long,
        durationMs: Long
    ): Boolean {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val json = JSONObject()
            .put("image_base64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            .put("subtitle", subtitle)
            .put("title", title)
            .put("position_ms", positionMs)
            .put("duration_ms", durationMs)
        val request = Request.Builder()
            .url(UPLOAD_URL)
            .header("X-Vocab-Token", UPLOAD_TOKEN)
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            return response.isSuccessful
        }
    }
}
