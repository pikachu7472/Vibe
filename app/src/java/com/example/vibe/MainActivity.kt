package com.example.vibe   // <-- CHANGE this line to match the package line in YOUR project

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.Detection
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var tts: TextToSpeech
    private lateinit var cameraExecutor: ExecutorService

    private var ttsReady = false
    private var tamil = false
    @Volatile private var detector: ObjectDetector? = null
    private var lastRun = 0L
    private val lastSaid = HashMap<String, Long>()

    private val taNames = mapOf(
        "person" to "நபர்", "chair" to "நாற்காலி", "car" to "கார்", "motorcycle" to "மோட்டார் சைக்கிள்",
        "bicycle" to "சைக்கிள்", "bus" to "பேருந்து", "truck" to "லாரி", "dog" to "நாய்", "cat" to "பூனை",
        "cow" to "மாடு", "horse" to "குதிரை", "sheep" to "ஆடு", "bench" to "பெஞ்ச்", "couch" to "சோபா",
        "bed" to "கட்டில்", "dining table" to "மேசை", "potted plant" to "செடி", "traffic light" to "சிக்னல் விளக்கு",
        "stop sign" to "நிறுத்த அடையாளம்", "bottle" to "பாட்டில்", "suitcase" to "பெட்டி", "backpack" to "பை",
        "fire hydrant" to "தீயணைப்பு குழாய்", "umbrella" to "குடை", "train" to "ரயில்", "boat" to "படகு"
    )

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else say("Camera permission is needed.", "கேமரா அனுமதி தேவை.")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // ---- simple screen built in code (no layout file needed) ----
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = FrameLayout(this)
        previewView = PreviewView(this)
        root.addView(previewView, FrameLayout.LayoutParams(match, match))

        statusText = TextView(this).apply {
            textSize = 26f
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            gravity = Gravity.CENTER
            setPadding(24, 32, 24, 32)
            text = "Starting..."
        }
        root.addView(statusText, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val enBtn = Button(this).apply { text = "English"; setOnClickListener { setLanguage(false) } }
        val taBtn = Button(this).apply { text = "தமிழ்"; setOnClickListener { setLanguage(true) } }
        bar.addView(enBtn, LinearLayout.LayoutParams(0, wrap, 1f))
        bar.addView(taBtn, LinearLayout.LayoutParams(0, wrap, 1f))
        root.addView(bar, FrameLayout.LayoutParams(match, wrap, Gravity.TOP))
        setContentView(root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        tts = TextToSpeech(this, this)

        // ---- load the object-detection model in the background ----
        Thread {
            try {
                val base = BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build()
                val opts = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(base)
                    .setScoreThreshold(0.5f)
                    .setMaxResults(5)
                    .setRunningMode(RunningMode.IMAGE)
                    .build()
                detector = ObjectDetector.createFromOptions(this, opts)
            } catch (e: Exception) {
                runOnUiThread { statusText.text = "Model error: ${e.message}" }
            }
        }.start()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // ---------------- speech ----------------
    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) tts.setLanguage(Locale("en", "IN"))
    }

    private fun setLanguage(useTamil: Boolean) {
        tamil = useTamil
        if (!ttsReady) return
        val result = tts.setLanguage(if (useTamil) Locale("ta", "IN") else Locale("en", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(this, "Install this voice: Settings > Text-to-speech", Toast.LENGTH_LONG).show()
        }
        say("English selected.", "தமிழ் தேர்ந்தெடுக்கப்பட்டது.")
    }

    private fun say(en: String, ta: String, urgent: Boolean = true) {
        val text = if (tamil) ta else en
        runOnUiThread { statusText.text = text }
        if (ttsReady) {
            tts.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "vibe")
        }
    }

    // ---------------- camera ----------------
    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(cameraExecutor) { proxy -> analyze(proxy) }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            say("Obstacle watching is on.", "தடைகளைக் கண்காணிக்கிறேன்.")
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            val det = detector
            if (det == null || now - lastRun < 500) return      // about 2 checks per second
            lastRun = now

            val raw = proxy.toBitmap()
            val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            val result = det.detect(BitmapImageBuilder(bmp).build())
            handleDetections(result.detections(), bmp.width, bmp.height)
        } catch (e: Exception) {
            runOnUiThread { statusText.text = "Error: ${e.message}" }
        } finally {
            proxy.close()
        }
    }

    // ---------------- alerts ----------------
    private fun handleDetections(dets: List<Detection>, w: Int, h: Int) {
        var bestName: String? = null
        var bestRatio = 0f
        var bestCx = 0.5f
        for (d in dets) {
            val cat = d.categories().firstOrNull() ?: continue
            if (cat.score() < 0.5f) continue
            val box = d.boundingBox()
            val ratio = box.height() / h
            if (ratio < 0.12f) continue                          // too small = far away
            if (ratio > bestRatio) {
                bestRatio = ratio
                bestName = cat.categoryName()
                bestCx = box.centerX() / w
            }
        }
        val name = bestName ?: return

        val close = if (bestRatio > 0.35f) 2 else if (bestRatio > 0.18f) 1 else 0
        if (close >= 1) beep((bestCx - 0.5f) * 2f, close)        // left ear = left side

        val placeEn = if (bestCx < 0.33f) "on your left" else if (bestCx > 0.66f) "on your right" else "ahead"
        val placeTa = if (bestCx < 0.33f) "இடதுபுறம்" else if (bestCx > 0.66f) "வலதுபுறம்" else "நேராக"
        val distEn = if (close == 2) ", very close, stop" else if (close == 1) ", near" else ""
        val distTa = if (close == 2) ", மிக அருகில், நில்லுங்கள்" else if (close == 1) ", அருகில்" else ""

        val key = name + placeEn + close
        val now = System.currentTimeMillis()
        val gap = if (close == 2) 2000L else 4000L
        val last = lastSaid[key] ?: 0L
        if (now - last > gap) {
            lastSaid[key] = now
            say("$name, $placeEn$distEn", "${taNames[name] ?: name}, $placeTa$distTa", urgent = close == 2)
        }
    }

    // Short beep: pan -1 = left ear only, +1 = right ear only. Higher pitch = closer.
    private fun beep(pan: Float, closeness: Int) {
        val rate = 22050
        val n = rate * 120 / 1000
        val freq = 500.0 + closeness * 250.0
        val left = (1f - pan).coerceIn(0f, 1f)
        val right = (1f + pan).coerceIn(0f, 1f)
        val buf = ShortArray(n * 2)
        for (i in 0 until n) {
            val v = sin(2.0 * PI * freq * i / rate) * 9000.0
            buf[2 * i] = (v * left).toInt().toShort()
            buf[2 * i + 1] = (v * right).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(buf.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(buf, 0, buf.size)
        track.play()
        Handler(Looper.getMainLooper()).postDelayed({ track.release() }, 400)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        tts.shutdown()
        detector?.close()
    }
}

