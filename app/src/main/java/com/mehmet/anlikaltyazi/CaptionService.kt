package com.mehmet.anlikaltyazi

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import kotlin.concurrent.thread

class CaptionService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var overlay: TextView? = null
    private var translator: Translator? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var translating = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            "caption", "Altyazı", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "caption")
            .setContentTitle("Anlık Altyazı çalışıyor")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        startForeground(1, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val code = intent.getIntExtra("code", Activity.RESULT_CANCELED)
        val mp = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(code, data)
        if (mp == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, main)
        projection = mp

        translator = Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.TURKISH)
            .build())

        showOverlay()
        running = true
        worker = thread { listen(mp) }
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        val view = TextView(this).apply {
            text = "Dinleniyor..."
            textSize = 18f
            maxLines = 4
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            setPadding(24, 12, 24, 12)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            y = 150
            alpha = 0.8f
        }
        getSystemService(WindowManager::class.java).addView(view, params)
        overlay = view
    }

    private fun listen(mp: MediaProjection) {
        var record: AudioRecord? = null
        var model: Model? = null
        var recognizer: Recognizer? = null
        try {
            model = Model(File(filesDir, "model").absolutePath)
            recognizer = Recognizer(model, 16000f)
            val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            record = AudioRecord.Builder()
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(16000)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build())
                .setBufferSizeInBytes(32000)
                .setAudioPlaybackCaptureConfig(config)
                .build()
            record.startRecording()

            val buffer = ShortArray(3200)
            var last = ""
            while (running) {
                val count = record.read(buffer, 0, buffer.size)
                if (count <= 0) continue
                if (recognizer.acceptWaveForm(buffer, count)) {
                    val text = JSONObject(recognizer.result).optString("text")
                    if (text.isNotBlank()) show(text, true)
                } else {
                    val text = JSONObject(recognizer.partialResult).optString("partial")
                    if (text.isNotBlank() && text != last) {
                        last = text
                        show(text, false)
                    }
                }
            }
        } catch (e: Exception) {
            main.post { overlay?.text = "Hata: ${e.message}" }
        } finally {
            record?.release()
            recognizer?.close()
            model?.close()
        }
    }

    private fun show(english: String, isFinal: Boolean) {
        if (translating && !isFinal) return
        translating = true
        translator?.translate(english.takeLast(200))
            ?.addOnSuccessListener {
                overlay?.text = it
                translating = false
            }
            ?.addOnFailureListener { translating = false }
    }

    override fun onDestroy() {
        running = false
        worker?.join(1000)
        overlay?.let { getSystemService(WindowManager::class.java).removeView(it) }
        overlay = null
        translator?.close()
        projection?.stop()
        super.onDestroy()
    }
}
