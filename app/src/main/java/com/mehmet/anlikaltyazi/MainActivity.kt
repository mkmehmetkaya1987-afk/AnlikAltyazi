package com.mehmet.anlikaltyazi

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.File
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            text = "Hazır"
            textSize = 18f
            gravity = Gravity.CENTER
        }
        val start = Button(this).apply {
            text = "Altyazıyı başlat"
            setOnClickListener { checkPermissions() }
        }
        val stop = Button(this).apply {
            text = "Durdur"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptionService::class.java))
                status.text = "Durduruldu"
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(status)
            addView(start)
            addView(stop)
        })
    }

    private fun checkPermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 1)
            status.text = "İzin verdikten sonra tekrar başlat"
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
            status.text = "Üstte gösterme iznini aç, sonra tekrar başlat"
            return
        }
        prepareModels()
    }

    private fun prepareModels() {
        status.text = "Modeller hazırlanıyor..."
        thread {
            try {
                downloadSpeechModel()
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.TURKISH)
                    .build()
                val translator = Translation.getClient(options)
                translator.downloadModelIfNeeded()
                    .addOnSuccessListener {
                        translator.close()
                        askCapture()
                    }
                    .addOnFailureListener { status.text = "Çeviri modeli hatası: ${it.message}" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "İndirme hatası: ${e.message}" }
            }
        }
    }

    private fun downloadSpeechModel() {
        val target = File(filesDir, "model")
        if (target.exists()) return
        val temp = File(filesDir, "model_tmp")
        temp.deleteRecursively()
        val url = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        ZipInputStream(URL(url).openStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.substringAfter('/')
                if (name.isEmpty() || name.contains("..")) continue
                val file = File(temp, name)
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        if (!temp.renameTo(target)) throw Exception("Model kaydedilemedi")
    }

    private fun askCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), 2)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, CaptionService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            startForegroundService(intent)
            status.text = "Çalışıyor. Şimdi videonu aç."
        }
    }
}
