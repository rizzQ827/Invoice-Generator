package com.bricon.pendamping

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object Backup {
    private const val SUB = "Invoice Maker/Cadangan"

    fun write(ctx: Context, name: String, json: String) {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= 29) {
            val rel = Environment.DIRECTORY_DOWNLOADS + "/" + SUB + "/"
            val cr = ctx.contentResolver
            val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            var uri: Uri? = null
            cr.query(col, arrayOf(MediaStore.MediaColumns._ID),
                MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                arrayOf(safe, rel), null)?.use { c -> if (c.moveToFirst()) uri = Uri.withAppendedPath(col, c.getLong(0).toString()) }
            if (uri == null) {
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                }
                uri = cr.insert(col, v)
            }
            uri?.let { u -> cr.openOutputStream(u, "wt")?.use { it.write(bytes) } }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB)
            dir.mkdirs(); File(dir, safe).writeBytes(bytes)
        }
        Web.prefs(ctx).edit().putLong("backup_at", System.currentTimeMillis()).putString("backup_name", safe).apply()
    }

    fun info(ctx: Context): String {
        val p = Web.prefs(ctx)
        return "{\"at\":" + p.getLong("backup_at", 0) + ",\"name\":" + org.json.JSONObject.quote(p.getString("backup_name", "") ?: "") + ",\"folder\":\"Download/" + SUB + "\"}"
    }
}
