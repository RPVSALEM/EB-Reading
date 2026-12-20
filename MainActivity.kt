package com.ebreading.eb_reading

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File

class MainActivity : FlutterActivity() {
    private var pickResult: MethodChannel.Result? = null
    private val prefs get() = getSharedPreferences("eb", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    /** Photo shared from WhatsApp ("Share" -> EB Reading) is stored as a pending image. */
    private fun handleShare(i: Intent?) {
        if (i == null) return
        val uris = ArrayList<Uri>()
        try {
            if (i.action == Intent.ACTION_SEND && (i.type ?: "").startsWith("image/")) {
                val u: Uri? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
                if (u != null) uris.add(u)
            } else if (i.action == Intent.ACTION_SEND && (i.type ?: "").startsWith("text/")) {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT)
                if (!txt.isNullOrBlank()) {
                    File(File(filesDir, "pending").apply { mkdirs() }, "${System.currentTimeMillis()}.txt").writeText(txt)
                    setIntent(Intent())
                }
                return
            } else if (i.action == Intent.ACTION_SEND_MULTIPLE) {
                val l: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                if (l != null) uris.addAll(l)
            }
        } catch (e: Exception) { }
        if (uris.isEmpty()) return
        val dir = File(filesDir, "pending").apply { mkdirs() }
        var n = 0
        for (u in uris) {
            try {
                File(dir, "${System.currentTimeMillis()}_${n++}.jpg").writeBytes(shrink(u) ?: continue)
            } catch (e: Exception) { }
        }
        setIntent(Intent())
    }

    private fun shrink(uri: Uri): ByteArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / s > 2400) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 91) return
        val r = pickResult ?: return
        pickResult = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) { r.success(mapOf("ok" to false)); return }
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: Exception) { }
        prefs.edit().putString("uri", uri.toString()).apply()
        var name = ""
        try {
            contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) ?: ""
            }
        } catch (e: Exception) { }
        r.success(mapOf("ok" to true, "name" to name))
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "eb/native").setMethodCallHandler { call, result ->
            try {
                val pend = File(filesDir, "pending").apply { mkdirs() }
                when (call.method) {
                    "drivePick" -> {
                        val create = (call.arguments as Map<*, *>)["mode"] == "create"
                        val i = Intent(if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
                        i.addCategory(Intent.CATEGORY_OPENABLE)
                        i.type = if (create) "application/json" else "*/*"
                        if (create) i.putExtra(Intent.EXTRA_TITLE, "eb_data.json")
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        pickResult = result
                        startActivityForResult(i, 91)
                    }
                    "driveDown" -> {
                        val u = prefs.getString("uri", null)
                        if (u == null) result.success(mapOf("error" to "Drive கோப்பு தேர்வு செய்யப்படவில்லை"))
                        else {
                            val t = contentResolver.openInputStream(Uri.parse(u))?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                            result.success(mapOf("text" to (if (t.isBlank()) null else t)))
                        }
                    }
                    "driveUp" -> {
                        val u = prefs.getString("uri", null)
                        if (u == null) result.success(mapOf("error" to "Drive கோப்பு தேர்வு செய்யப்படவில்லை"))
                        else {
                            val t = (call.arguments as Map<*, *>)["text"] as String
                            contentResolver.openOutputStream(Uri.parse(u), "wt")?.use { it.write(t.toByteArray(Charsets.UTF_8)) }
                            result.success(mapOf("ok" to 1))
                        }
                    }
                    "driveOff" -> { prefs.edit().remove("uri").apply(); result.success(mapOf("ok" to 1)) }
                    "shareText" -> {
                        val t = (call.arguments as Map<*, *>)["text"] as String
                        val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, t) }
                        try {
                            startActivity(Intent(i).setPackage("com.whatsapp"))
                        } catch (e: ActivityNotFoundException) {
                            startActivity(Intent.createChooser(i, "அனுப்பு"))
                        }
                        result.success(mapOf("ok" to 1))
                    }
                    "listPending" -> {
                        val names = (pend.listFiles { f -> f.name.endsWith(".jpg") || f.name.endsWith(".txt") } ?: arrayOf()).map { it.name }.sorted()
                        result.success(mapOf("names" to names))
                    }
                    "readPending" -> {
                        val n = File((call.arguments as Map<*, *>)["name"] as String).name
                        val js = File(pend, n.removeSuffix(".jpg") + ".json")
                        if (n.endsWith(".txt")) { result.success(mapOf("text" to File(pend, n).readText())); return@setMethodCallHandler }
                        result.success(
                            mapOf(
                                "b64" to Base64.encodeToString(File(pend, n).readBytes(), Base64.NO_WRAP),
                                "json" to (if (js.exists()) js.readText() else null)
                            )
                        )
                    }
                    "deletePending" -> {
                        val n = File((call.arguments as Map<*, *>)["name"] as String).name
                        File(pend, n).delete(); File(pend, n.removeSuffix(".jpg") + ".json").delete()
                        result.success(mapOf("ok" to 1))
                    }
                    else -> result.success(mapOf("ok" to 1))
                }
            } catch (e: Exception) {
                result.success(mapOf("error" to e.toString()))
            }
        }
    }
}
