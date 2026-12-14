package com.faceswap.app

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private var videoUri: Uri? = null
    private var faceUri: Uri? = null
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val h = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) {
        it?.let { videoUri = it; status.text = "Video chuna" }
    }
    private val pickFace = registerForActivityResult(ActivityResultContracts.GetContent()) {
        it?.let { faceUri = it; status.text = "Chehra chuna" }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 90, 44, 40)
            setBackgroundColor(0xFF0A0E14.toInt())
        }
        fun lbl(t: String) = TextView(this).apply {
            text = t; setTextColor(0xFFE6EDF3.toInt()); textSize = 15f
            setPadding(0, 26, 0, 10)
        }
        fun btn(t: String, f: () -> Unit) = Button(this).apply {
            text = t; setOnClickListener { f() }
        }
        status = TextView(this).apply {
            text = "Video + chehra chuno"; setTextColor(0xFF8FA1B8.toInt())
            setPadding(0, 44, 0, 0)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = ProgressBar.GONE; setPadding(0, 24, 0, 0)
        }
        root.addView(lbl("1 - Target video"))
        root.addView(btn("Video chuno") { pickVideo.launch("video/*") })
        root.addView(lbl("2 - Chehra (photo)"))
        root.addView(btn("Photo chuno") { pickFace.launch("image/*") })
        root.addView(lbl("3 - Swap"))
        root.addView(btn("Face Swap karo") { start() })
        root.addView(progress)
        root.addView(status)
        setContentView(root)
    }

    private fun start() {
        val v = videoUri; val f = faceUri
        if (v == null || f == null) { status.text = "Dono chuno pehle"; return }
        if (Config.TOKEN.startsWith("r8_PASTE")) { status.text = "Config.kt me token daalo"; return }
        progress.visibility = ProgressBar.VISIBLE; progress.progress = 5
        status.text = "Upload ho raha hai..."
        Thread {
            try {
                val vUrl = upload(copyToCache(v, "in.mp4"), "video/mp4")
                ui { progress.progress = 30 }
                val fUrl = upload(copyToCache(f, "face.jpg"), "image/jpeg")
                ui { progress.progress = 45; status.text = "Job bheji..." }
                val input = JSONObject()
                    .put(Config.FIELD_VIDEO, vUrl)
                    .put(Config.FIELD_FACE, fUrl)
                val body = JSONObject()
                    .put("version", Config.VERSION)
                    .put("input", input)
                    .toString()
                val res = client.newCall(
                    Request.Builder()
                        .url("https://api.replicate.com/v1/predictions")
                        .header("Authorization", "Token " + Config.TOKEN)
                        .post(body.toRequestBody("application/json".toMediaType()))
                        .build()
                ).execute()
                val txt = res.body!!.string()
                if (!res.isSuccessful) { ui { status.text = "API: $txt" }; return@Thread }
                poll(JSONObject(txt).getString("id"))
            } catch (e: Exception) {
                ui { status.text = "Error: ${e.message}" }
            }
        }.start()
    }

    private fun upload(file: File, mime: String): String {
        val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("content", file.name, file.asRequestBody(mime.toMediaType()))
            .build()
        val res = client.newCall(
            Request.Builder()
                .url("https://api.replicate.com/v1/files")
                .header("Authorization", "Token " + Config.TOKEN)
                .post(mp).build()
        ).execute()
        return JSONObject(res.body!!.string())
            .getJSONObject("urls").getString("get")
    }

    private fun poll(id: String) {
        Thread {
            repeat(200) {
                Thread.sleep(3000)
                try {
                    val res = client.newCall(
                        Request.Builder()
                            .url("https://api.replicate.com/v1/predictions/$id")
                            .header("Authorization", "Token " + Config.TOKEN)
                            .build()
                    ).execute()
                    val j = JSONObject(res.body!!.string())
                    when (j.optString("status")) {
                        "succeeded" -> {
                            val out = j.opt("output")
                            val url = when (out) {
                                is String -> out
                                is JSONArray -> if (out.length() > 0) out.getString(0) else ""
                                else -> ""
                            }
                            if (url.isEmpty()) ui { status.text = "Output khali" } else download(url)
                            return@Thread
                        }
                        "failed", "canceled" -> {
                            ui { status.text = "Fail: " + j.optString("error") }
                            return@Thread
                        }
                        "processing" -> ui { progress.progress = 70 }
                    }
                } catch (_: Exception) {}
            }
            ui { status.text = "Timeout" }
        }.start()
    }

    private fun download(url: String) {
        ui { progress.progress = 92; status.text = "Download..." }
        try {
            val out = File(getExternalFilesDir(null), "result.mp4")
            client.newCall(Request.Builder().url(url).build())
                .execute().body!!.byteStream().use { i ->
                    FileOutputStream(out).use { o -> i.copyTo(o) }
                }
            ui {
                progress.progress = 100
                status.text = "Save: " + out.absolutePath
                progress.visibility = ProgressBar.GONE
            }
        } catch (e: Exception) {
            ui { status.text = "Download fail: ${e.message}" }
        }
    }

    private fun copyToCache(u: Uri, name: String): File {
        val f = File(cacheDir, name)
        contentResolver.openInputStream(u)!!.use { i ->
            FileOutputStream(f).use { o -> i.copyTo(o) }
        }
        return f
    }

    private fun ui(b: () -> Unit) = h.post(b)
}
