package com.daquv.quring.downloads

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.File
import java.io.IOException

/** Copies a file of the app's own cache into the phone's Downloads. No permission is asked: the entry is this app's own. */
class DownloadsModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("QuringDownloads")

    // False below Android 10, whose Downloads needs the storage permission: the caller offers the share sheet instead.
    AsyncFunction("save") { fileUri: String, name: String, mime: String ->
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return@AsyncFunction false
      }
      val resolver = (appContext.reactContext ?: throw Exceptions.ReactContextLost()).contentResolver
      val path = Uri.parse(fileUri).path ?: throw IOException("not a file address")
      val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        if (mime.isNotEmpty()) put(MediaStore.Downloads.MIME_TYPE, mime)
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.Downloads.IS_PENDING, 1)
      }
      val entry = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no entry in Downloads")
      try {
        val out = resolver.openOutputStream(entry) ?: throw IOException("Downloads could not be written")
        out.use { to -> File(path).inputStream().use { it.copyTo(to) } }
        resolver.update(entry, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
      } catch (e: Exception) {
        resolver.delete(entry, null, null)
        throw e
      }
      true
    }
  }
}
