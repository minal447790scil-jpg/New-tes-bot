package com.salman.tpauto

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import android.app.ProgressDialog
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object Updater {
    private const val RELEASE_API =
        "https://api.github.com/repos/minal447790scil-jpg/New-tes-bot/releases/latest"

    fun check(activity: Activity, silent: Boolean) {
        thread {
            try {
                val conn = URL(RELEASE_API).openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                if (conn.responseCode != 200) {
                    if (!silent) toast(activity, "No update found")
                    return@thread
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val tag = json.optString("tag_name", "")
                val latestCode = tag.removePrefix("v").toIntOrNull() ?: 0
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url")
                        }
                    }
                }
                val current = BuildConfig.VERSION_CODE
                activity.runOnUiThread {
                    if (latestCode > current && apkUrl != null) {
                        AlertDialog.Builder(activity)
                            .setTitle("Update available")
                            .setMessage("New version is ready. Your stored data will stay safe.")
                            .setPositiveButton("Download and install") { _, _ ->
                                downloadAndInstall(activity, apkUrl)
                            }
                            .setNegativeButton("Later", null)
                            .show()
                    } else if (!silent) {
                        toast(activity, "App is up to date")
                    }
                }
            } catch (e: Exception) {
                if (!silent) toast(activity, "Update check failed: ${e.message}")
            }
        }
    }

    private fun downloadAndInstall(activity: Activity, url: String) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            toast(activity, "Allow install permission, then tap update again")
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        val progress = ProgressDialog(activity).apply {
            setTitle("Downloading update")
            setMessage("Please wait...")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setCancelable(false)
            show()
        }
        thread {
            var lastError: Exception? = null
            for (attempt in 1..4) {
                try {
                    val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                    val file = File(dir, "update.apk")
                    var currentUrl = url
                    var conn: HttpURLConnection
                    var hops = 0
                    while (true) {
                        conn = URL(currentUrl).openConnection() as HttpURLConnection
                        conn.instanceFollowRedirects = false
                        conn.setRequestProperty("User-Agent", "TeenPattiAuto")
                        conn.connectTimeout = 15000
                        conn.readTimeout = 60000
                        val code = conn.responseCode
                        if (code in 300..399) {
                            currentUrl = conn.getHeaderField("Location") ?: break
                            conn.disconnect()
                            if (++hops > 5) break
                        } else break
                    }
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var downloaded = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val pct = (downloaded * 100 / total).toInt()
                                    activity.runOnUiThread {
                                        progress.progress = pct
                                        progress.setMessage(
                                            "Downloading... $pct% " +
                                                "(${downloaded / 1048576} MB / ${total / 1048576} MB)"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (file.length() < 1_000_000) {
                        throw Exception("File incomplete, retrying")
                    }
                    val uri = FileProvider.getUriForFile(
                        activity, "com.salman.tpauto.fileprovider", file
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.runOnUiThread {
                        progress.progress = 100
                        progress.setMessage("Download complete 100%")
                    }
                    Thread.sleep(600)
                    activity.runOnUiThread {
                        progress.dismiss()
                        AlertDialog.Builder(activity)
                            .setTitle("Download complete")
                            .setMessage("Update is ready. Install now? Your data will stay safe.")
                            .setPositiveButton("Install") { _, _ ->
                                activity.startActivity(intent)
                            }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                    return@thread
                } catch (e: Exception) {
                    lastError = e
                    Thread.sleep(2000L * attempt)
                }
            }
            activity.runOnUiThread { progress.dismiss() }
            toast(activity, "Download failed: ${lastError?.message}. Turn VPN off and try again")
        }
    }

    private fun toast(activity: Activity, msg: String) {
        activity.runOnUiThread {
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        }
    }
}
