package com.nergalithfieldnode

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.speech.RecognizerIntent
import androidx.core.content.FileProvider
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FieldNodeModule(private val context: ReactApplicationContext) :
    ReactContextBaseJavaModule(context), ActivityEventListener {

  private val dbHelper = FieldNodeDatabase(context)
  private var cameraPromise: Promise? = null
  private var pendingCameraPhoto: File? = null
  private var pendingCameraLatitude: Double? = null
  private var pendingCameraLongitude: Double? = null
  private var pendingCameraTimestamp: Long = 0L
  private var voicePromise: Promise? = null

  init {
    context.addActivityEventListener(this)
  }

  override fun getName(): String = "FieldNodeNative"

  @ReactMethod
  fun initialize(promise: Promise) {
    try {
      dbHelper.writableDatabase
      ensureDirectories()
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("INIT_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun isPinConfigured(promise: Promise) {
    try {
      promise.resolve(pinPrefs().contains(PIN_HASH_KEY))
    } catch (error: Exception) {
      promise.reject("PIN_CHECK_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun getThemeMode(promise: Promise) {
    try {
      promise.resolve(settingsPrefs().getString(THEME_MODE_KEY, "dark"))
    } catch (error: Exception) {
      promise.reject("THEME_LOAD_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun setThemeMode(mode: String, promise: Promise) {
    try {
      val normalized = mode.trim().lowercase(Locale.US)
      if (normalized != "dark" && normalized != "light") {
        promise.reject("THEME_INVALID", "Theme must be dark or light.")
        return
      }
      settingsPrefs().edit().putString(THEME_MODE_KEY, normalized).apply()
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("THEME_SAVE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun setPin(pin: String, promise: Promise) {
    try {
      if (!pin.matches(Regex("\\d{4}"))) {
        promise.reject("PIN_INVALID", "PIN must be exactly 4 digits.")
        return
      }
      pinPrefs().edit().putString(PIN_HASH_KEY, sha256(pin)).apply()
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("PIN_SAVE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun verifyPin(pin: String, promise: Promise) {
    try {
      val stored = pinPrefs().getString(PIN_HASH_KEY, null)
      promise.resolve(stored != null && stored == sha256(pin))
    } catch (error: Exception) {
      promise.reject("PIN_VERIFY_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun getNextReportId(promise: Promise) {
    try {
      promise.resolve(nextReportId("FR-"))
    } catch (error: Exception) {
      promise.reject("NEXT_ID_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun startVoiceInput(promise: Promise) {
    val activity = context.currentActivity
    if (activity == null) {
      promise.reject("NO_ACTIVITY", "Voice input is not available right now.")
      return
    }
    if (voicePromise != null) {
      promise.reject("VOICE_BUSY", "Voice input is already active.")
      return
    }

    try {
      val intent =
          Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
          }
      if (intent.resolveActivity(context.packageManager) == null) {
        promise.reject("NO_VOICE", "Speech recognition is not available on this device.")
        return
      }
      voicePromise = promise
      activity.startActivityForResult(intent, VOICE_INPUT_REQUEST)
    } catch (error: Exception) {
      voicePromise = null
      promise.reject("VOICE_FAILED", error.message, error)
    }
  }

  private fun nextReportId(prefix: String): String {
    val db = dbHelper.readableDatabase
    db.rawQuery(
            "SELECT report_id FROM reports WHERE report_id LIKE ? AND report_id NOT LIKE 'DRAFT_%' ORDER BY report_id DESC LIMIT 1",
            arrayOf("${prefix}%")
        )
        .use { cursor ->
          val next =
              if (cursor.moveToFirst()) {
                val lastNumber = cursor.getString(0).removePrefix(prefix).toIntOrNull() ?: 0
                lastNumber + 1
              } else {
                1
              }
          return String.format(Locale.US, "%s%04d", prefix, next)
        }
  }

  @ReactMethod
  fun listReports(promise: Promise) {
    try {
      val list = Arguments.createArray()
      val db = dbHelper.readableDatabase
      db.rawQuery("SELECT * FROM reports WHERE report_id NOT LIKE 'DRAFT_%' ORDER BY timestamp DESC", null).use { cursor ->
        while (cursor.moveToNext()) {
          list.pushMap(reportFromCursor(cursor))
        }
      }
      promise.resolve(list)
    } catch (error: Exception) {
      promise.reject("LIST_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun saveReport(report: ReadableMap, promise: Promise) {
    try {
      val reportId = report.getString("report_id") ?: return promise.reject("INVALID_REPORT", "Missing report ID")
      val latitude = nullableDouble(report, "latitude")
      val longitude = nullableDouble(report, "longitude")
      val locationDescription =
          if (report.hasKey("location_description") && !report.isNull("location_description")) {
            report.getString("location_description") ?: ""
          } else {
            ""
          }
      val sourceReliability =
          if (report.hasKey("source_reliability") && !report.isNull("source_reliability")) {
            report.getString("source_reliability") ?: "F"
          } else {
            "F"
          }
      val values = ContentValues().apply {
        put("report_id", reportId)
        put("observer", report.getString("observer") ?: "")
        put("timestamp", report.getString("timestamp") ?: "")
        put("latitude", latitude)
        put("longitude", longitude)
        put("location_description", locationDescription)
        put("type", report.getString("type") ?: "Other")
        put("source_reliability", sourceReliability)
        put("notes", report.getString("notes") ?: "")
        put("salute_json", saluteJsonFromReport(report))
        put("photos", arrayToJson(report.getArray("photos")))
      }
      val db = dbHelper.writableDatabase
      db.insertWithOnConflict("reports", null, values, SQLiteDatabase.CONFLICT_REPLACE)
      promise.resolve(mapFromValues(values))
    } catch (error: Exception) {
      promise.reject("SAVE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun deleteReport(reportId: String, promise: Promise) {
    try {
      val count = dbHelper.writableDatabase.delete("reports", "report_id = ?", arrayOf(reportId))
      promise.resolve(count >= 0)
    } catch (error: Exception) {
      promise.reject("DELETE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun saveDraft(kind: String, draftJson: String, promise: Promise) {
    try {
      val reportId = draftId(kind)
      val values = ContentValues().apply {
        put("report_id", reportId)
        put("observer", "")
        put("timestamp", isoNow())
        put("latitude", null as Double?)
        put("longitude", null as Double?)
        put("location_description", "")
        put("type", "Other")
        put("source_reliability", "F")
        put("notes", draftJson)
        put("salute_json", "{}")
        put("photos", "[]")
      }
      dbHelper.writableDatabase.insertWithOnConflict("reports", null, values, SQLiteDatabase.CONFLICT_REPLACE)
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("DRAFT_SAVE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun loadDraft(kind: String, promise: Promise) {
    try {
      dbHelper.readableDatabase
          .rawQuery("SELECT notes FROM reports WHERE report_id = ? LIMIT 1", arrayOf(draftId(kind)))
          .use { cursor ->
            promise.resolve(if (cursor.moveToFirst()) cursor.getString(0) else null)
          }
    } catch (error: Exception) {
      promise.reject("DRAFT_LOAD_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun clearDraft(kind: String, promise: Promise) {
    try {
      dbHelper.writableDatabase.delete("reports", "report_id = ?", arrayOf(draftId(kind)))
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("DRAFT_CLEAR_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun eraseAllData(promise: Promise) {
    try {
      dbHelper.writableDatabase.delete("reports", null, null)
      deleteDirectoryContents(photoDir())
      deleteExportFiles()
      ensureDirectories()
      pinPrefs().edit().clear().apply()
      settingsPrefs().edit().clear().apply()
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("ERASE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun captureLocation(promise: Promise) {
    try {
      if (
          context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
              PackageManager.PERMISSION_GRANTED
      ) {
        promise.reject("LOCATION_PERMISSION", "Location permission has not been granted.")
        return
      }
      val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
      val providers = listOf(LocationManager.GPS_PROVIDER)
      val freshLocation = providers.mapNotNull { provider ->
        runCatching {
          if (manager.isProviderEnabled(provider)) manager.getLastKnownLocation(provider) else null
        }.getOrNull()
      }.maxByOrNull { it.time }?.takeIf { location ->
        System.currentTimeMillis() - location.time <= LAST_KNOWN_LOCATION_MAX_AGE_MS
      }

      if (freshLocation == null) {
        requestLiveLocation(manager, providers, promise)
      } else {
        promise.resolve(locationToMap(freshLocation))
      }
    } catch (error: Exception) {
      promise.reject("LOCATION_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun takePhoto(options: ReadableMap, promise: Promise) {
    val activity = context.currentActivity
    if (activity == null) {
      promise.reject("NO_ACTIVITY", "The camera is not available.")
      return
    }
    if (
        context.checkSelfPermission(Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
    ) {
      promise.reject("CAMERA_PERMISSION", "Camera permission has not been granted.")
      return
    }
    if (cameraPromise != null) {
      promise.reject("CAMERA_BUSY", "The camera is already open.")
      return
    }

    try {
      val timestamp = System.currentTimeMillis()
      val photoFile = File(photoDir(), "img_$timestamp.jpg")
      val uri =
          FileProvider.getUriForFile(
              context,
              "${context.packageName}.fileprovider",
              photoFile
          )
      val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      if (intent.resolveActivity(context.packageManager) == null) {
        promise.reject("NO_CAMERA_APP", "No camera app is available on this device.")
        return
      }

      pendingCameraPhoto = photoFile
      pendingCameraLatitude = nullableDouble(options, "latitude")
      pendingCameraLongitude = nullableDouble(options, "longitude")
      pendingCameraTimestamp = timestamp
      cameraPromise = promise
      activity.startActivityForResult(intent, CAMERA_CAPTURE_REQUEST)
    } catch (error: Exception) {
      resetCameraCapture()
      promise.reject("CAMERA_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun exportReport(reportId: String, promise: Promise) {
    try {
      val report = findReport(reportId)
      if (report == null) {
        promise.reject("NOT_FOUND", "Report $reportId was not found.")
        return
      }
      promise.resolve(writePublicExport(reportId, report))
    } catch (error: Exception) {
      promise.reject("EXPORT_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun shareExport(uriString: String, filename: String, promise: Promise) {
    val activity = context.currentActivity
    if (activity == null) {
      promise.reject("NO_ACTIVITY", "Sharing is not available right now.")
      return
    }

    try {
      val uri = Uri.parse(uriString)
      val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, filename)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      activity.startActivity(Intent.createChooser(sendIntent, "Share $filename"))
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("SHARE_FAILED", error.message, error)
    }
  }

  @ReactMethod
  fun openExportsFolder(promise: Promise) {
    val activity = context.currentActivity
    if (activity == null) {
      promise.reject("NO_ACTIVITY", "Downloads cannot be opened right now.")
      return
    }

    try {
      val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      activity.startActivity(intent)
      promise.resolve(true)
    } catch (error: Exception) {
      promise.reject("OPEN_DOWNLOADS_FAILED", error.message, error)
    }
  }

  override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
    if (requestCode == CAMERA_CAPTURE_REQUEST) {
      finishCameraCapture(resultCode)
      return
    }
    if (requestCode == VOICE_INPUT_REQUEST) {
      finishVoiceInput(resultCode, data)
      return
    }
  }

  override fun onNewIntent(intent: Intent) = Unit

  private fun ensureDirectories() {
    photoDir().mkdirs()
  }

  private fun photoDir(): File = File(context.filesDir, "photos")

  private fun deleteDirectoryContents(directory: File) {
    if (!directory.exists()) {
      return
    }
    directory.listFiles()?.forEach { item ->
      if (item.isDirectory) {
        deleteDirectoryContents(item)
      }
      item.delete()
    }
  }

  private fun deleteExportFiles() {
    listOfNotNull(
            context.getExternalFilesDir("download")?.let { File(it, "exports") },
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, "exports") }
        )
        .forEach { directory ->
          deleteDirectoryContents(directory)
          directory.delete()
        }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
      val selection = "${MediaStore.Downloads.RELATIVE_PATH} = ?"
      val selectionArgs = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/NergalithFieldNode/")
      resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, selectionArgs, null)?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
        while (cursor.moveToNext()) {
          val itemUri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn))
          resolver.delete(itemUri, null, null)
        }
      }
      return
    }

    val exportDir =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "NergalithFieldNode"
        )
    deleteDirectoryContents(exportDir)
    exportDir.delete()
  }

  private fun requestLiveLocation(
      manager: LocationManager,
      providers: List<String>,
      promise: Promise
  ) {
    val provider = providers.firstOrNull { provider ->
      runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
    }
    if (provider == null) {
      promise.reject("LOCATION_EMPTY", "No location provider is enabled on this device.")
      return
    }

    val handler = Handler(Looper.getMainLooper())
    var finished = false
    lateinit var listener: LocationListener
    var timeoutRunnable: Runnable? = null

    fun finish(location: Location?, errorMessage: String? = null) {
      if (finished) {
        return
      }
      finished = true
      timeoutRunnable?.let { handler.removeCallbacks(it) }
      runCatching { manager.removeUpdates(listener) }
      if (location != null) {
        promise.resolve(locationToMap(location))
      } else {
        promise.reject("LOCATION_EMPTY", errorMessage ?: "No device location is available yet.")
      }
    }

    listener =
        object : LocationListener {
          override fun onLocationChanged(location: Location) {
            finish(location)
          }

          override fun onProviderDisabled(provider: String) = Unit
          override fun onProviderEnabled(provider: String) = Unit
        }

    try {
      timeoutRunnable = Runnable { finish(null, "No location fix was received within 10 seconds.") }
      manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
      handler.postDelayed(timeoutRunnable!!, LIVE_LOCATION_TIMEOUT_MS)
    } catch (error: SecurityException) {
      finish(null, "Location permission has not been granted.")
    } catch (error: Exception) {
      finish(null, error.message)
    }
  }

  private fun finishCameraCapture(resultCode: Int) {
    val promise = cameraPromise ?: return
    val photoFile = pendingCameraPhoto
    val latitude = pendingCameraLatitude
    val longitude = pendingCameraLongitude
    val timestamp = pendingCameraTimestamp
    resetCameraCapture()

    if (resultCode != Activity.RESULT_OK || photoFile == null || !photoFile.exists()) {
      photoFile?.delete()
      promise.reject("PHOTO_CANCELLED", "No photo was captured.")
      return
    }

    try {
      writePhotoMetadata(photoFile, timestamp, latitude, longitude)
      promise.resolve(photoFile.name)
    } catch (error: Exception) {
      promise.reject("PHOTO_METADATA_FAILED", error.message, error)
    }
  }

  private fun resetCameraCapture() {
    cameraPromise = null
    pendingCameraPhoto = null
    pendingCameraLatitude = null
    pendingCameraLongitude = null
    pendingCameraTimestamp = 0L
  }

  private fun finishVoiceInput(resultCode: Int, data: Intent?) {
    val promise = voicePromise ?: return
    voicePromise = null

    if (resultCode != Activity.RESULT_OK || data == null) {
      promise.reject("VOICE_CANCELLED", "No speech was recognized.")
      return
    }

    val matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
    val text = matches?.firstOrNull()?.trim()
    if (text.isNullOrBlank()) {
      promise.reject("VOICE_EMPTY", "No speech was recognized.")
      return
    }
    promise.resolve(text)
  }

  private fun writePhotoMetadata(photoFile: File, timestamp: Long, latitude: Double?, longitude: Double?) {
    val exif = ExifInterface(photoFile.absolutePath)
    val date = Date(if (timestamp > 0L) timestamp else System.currentTimeMillis())
    val formatted = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(date)
    exif.setAttribute(ExifInterface.TAG_DATETIME, formatted)
    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, formatted)
    exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, formatted)
    if (latitude != null && longitude != null) {
      writeGpsExif(exif, latitude, longitude)
    }
    exif.saveAttributes()
  }

  private fun writeGpsExif(exif: ExifInterface, latitude: Double, longitude: Double) {
    exif.setAttribute(
        ExifInterface.TAG_GPS_LATITUDE_REF,
        if (latitude >= 0) "N" else "S"
    )
    exif.setAttribute(
        ExifInterface.TAG_GPS_LATITUDE,
        coordinateToExif(latitude)
    )
    exif.setAttribute(
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        if (longitude >= 0) "E" else "W"
    )
    exif.setAttribute(
        ExifInterface.TAG_GPS_LONGITUDE,
        coordinateToExif(longitude)
    )
  }

  private fun coordinateToExif(value: Double): String {
    val absolute = kotlin.math.abs(value)
    val degrees = absolute.toInt()
    val minutesFloat = (absolute - degrees) * 60
    val minutes = minutesFloat.toInt()
    val seconds = ((minutesFloat - minutes) * 60 * 10000).toInt()
    return "$degrees/1,$minutes/1,$seconds/10000"
  }

  private fun writePublicExport(reportId: String, report: JSONObject): com.facebook.react.bridge.WritableMap {
    val filename = "$reportId.zip"
    val relativeFolder = "${Environment.DIRECTORY_DOWNLOADS}/NergalithFieldNode"
    val publicPath =
        "${Environment.getExternalStorageDirectory().absolutePath}/$relativeFolder/$filename"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      deleteExistingDownload(resolver, filename, relativeFolder)

      val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, filename)
        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
        put(MediaStore.Downloads.RELATIVE_PATH, relativeFolder)
        put(MediaStore.Downloads.IS_PENDING, 1)
      }
      val uri =
          resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
              ?: throw IllegalStateException("Unable to create export file in Downloads.")

      val photoCount =
          try {
            val included =
                resolver.openOutputStream(uri, "w").use { output ->
                  if (output == null) {
                    throw IllegalStateException("Unable to write export ZIP.")
                  }
                  writeZip(reportId, report, output)
                }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            included
          } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
          }

      return exportResult(filename, publicPath, uri.toString(), reportId, photoCount)
    }

    val exportDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NergalithFieldNode")
    exportDir.mkdirs()
    val zipFile = File(exportDir, filename)
    if (zipFile.exists()) {
      zipFile.delete()
    }
    val photoCount = zipFile.outputStream().use { output -> writeZip(reportId, report, output) }
    return exportResult(filename, zipFile.absolutePath, Uri.fromFile(zipFile).toString(), reportId, photoCount)
  }

  private fun writeZip(reportId: String, report: JSONObject, output: OutputStream): Int {
    val folderName = sanitizeZipPath(reportId)
    val folderPrefix = "$folderName/"
    var photoCount = 0
    val exportReport = enrichReportForExport(report)

    ZipOutputStream(BufferedOutputStream(output)).use { zip ->
      zip.setMethod(ZipOutputStream.DEFLATED)

      zip.putNextEntry(ZipEntry("manifest.json"))
      zip.write(exportManifest(exportReport).toString(2).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("$folderPrefix"))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("${folderPrefix}report.json"))
      zip.write(exportReport.toString(2).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      val photos = exportReport.optJSONArray("photos") ?: JSONArray()
      for (index in 0 until photos.length()) {
        val photoName = sanitizeFileName(photos.optString(index, ""))
        if (photoName.isBlank()) {
          continue
        }
        val source = File(photoDir(), photoName)
        if (!source.exists() || !source.isFile) {
          continue
        }
        zip.putNextEntry(ZipEntry("$folderPrefix$photoName"))
        FileInputStream(source).use { input -> input.copyTo(zip) }
        zip.closeEntry()
        photoCount += 1
      }
    }

    return photoCount
  }

  private fun enrichReportForExport(report: JSONObject): JSONObject {
    val copy = JSONObject(report.toString())
    val legacySalute = isSaluteReport(copy)
    val format = if (legacySalute) "SALUTE" else "FIELD_NODE"
    copy.put("report_format", format)
    copy.put("schema_version", if (legacySalute) 1 else 2)
    copy.put("app_version", APP_VERSION)
    if (legacySalute) {
      copy.put("salute", saluteObject(copy.optString("notes", "")))
    } else if (!copy.has("salute")) {
      copy.remove("salute")
    }
    return copy
  }

  private fun exportManifest(report: JSONObject): JSONObject {
    val photos = report.optJSONArray("photos") ?: JSONArray()
    return JSONObject().apply {
      put("report_id", report.optString("report_id"))
      put("timestamp", report.optString("timestamp"))
      put("format", report.optString("report_format"))
      put("photo_count", photos.length())
    }
  }

  private fun isSaluteReport(report: JSONObject): Boolean {
    return report.optString("report_id").startsWith("SL-") ||
        report.optString("notes").startsWith("=== SALUTE REPORT ===")
  }

  private fun saluteObject(notes: String): JSONObject {
    val values = mutableMapOf<String, String>()
    notes.split("\n").forEach { line ->
      val separator = line.indexOf(':')
      if (separator > 0) {
        val key = line.substring(0, separator).trim().lowercase(Locale.US)
        val value = line.substring(separator + 1).trim()
        values[key] = if (value == "Not given") "" else value
      }
    }
    return JSONObject().apply {
      put("Size", values["size"] ?: "")
      put("Activity", values["activity"] ?: "")
      put("Location", values["location"] ?: "")
      put("Unit", values["unit"] ?: "")
      put("Time", values["time"] ?: "")
      put("Equipment", values["equipment"] ?: "")
    }
  }

  private fun deleteExistingDownload(resolver: ContentResolver, filename: String, relativeFolder: String) {
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
    val selectionArgs = arrayOf(filename, "$relativeFolder/")
    resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, selectionArgs, null)?.use { cursor ->
      val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
      while (cursor.moveToNext()) {
        val itemUri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn))
        resolver.delete(itemUri, null, null)
      }
    }
  }

  private fun sanitizeZipPath(value: String): String {
    val cleaned = value.trim().replace('\\', '/').replace("..", "")
    return cleaned.trim('/').ifBlank { "export" }
  }

  private fun sanitizeFileName(value: String): String {
    val cleaned = value.trim().replace('\\', '/')
    val baseName = cleaned.substringAfterLast('/')
    return baseName.replace("..", "").ifBlank { "" }
  }

  private fun exportResult(
      filename: String,
      path: String,
      uri: String,
      reportId: String,
      photoCount: Int
  ) = Arguments.createMap().apply {
    putString("filename", filename)
    putString("path", path)
    putString("uri", uri)
    putString("reportId", reportId)
    putInt("photoCount", photoCount)
  }

  private fun findReport(reportId: String): JSONObject? {
    val db = dbHelper.readableDatabase
    db.rawQuery("SELECT * FROM reports WHERE report_id = ? LIMIT 1", arrayOf(reportId)).use { cursor ->
      return if (cursor.moveToFirst()) jsonFromCursor(cursor) else null
    }
  }

  private fun reportFromCursor(cursor: android.database.Cursor) = Arguments.createMap().apply {
    putString("report_id", cursor.getString(cursor.getColumnIndexOrThrow("report_id")))
    putString("observer", cursor.getString(cursor.getColumnIndexOrThrow("observer")))
    putString("timestamp", cursor.getString(cursor.getColumnIndexOrThrow("timestamp")))
    if (cursor.isNull(cursor.getColumnIndexOrThrow("latitude"))) putNull("latitude") else putDouble(
        "latitude",
        cursor.getDouble(cursor.getColumnIndexOrThrow("latitude"))
    )
    if (cursor.isNull(cursor.getColumnIndexOrThrow("longitude"))) putNull("longitude") else putDouble(
        "longitude",
        cursor.getDouble(cursor.getColumnIndexOrThrow("longitude"))
    )
    putString("location_description", cursor.getString(cursor.getColumnIndexOrThrow("location_description")))
    putString("type", cursor.getString(cursor.getColumnIndexOrThrow("type")))
    putString("source_reliability", cursor.getString(cursor.getColumnIndexOrThrow("source_reliability")))
    putString("notes", cursor.getString(cursor.getColumnIndexOrThrow("notes")))
    putMap("salute", saluteMapFromJson(cursor.getString(cursor.getColumnIndexOrThrow("salute_json"))))
    putArray("photos", jsonToArray(cursor.getString(cursor.getColumnIndexOrThrow("photos"))))
  }

  private fun jsonFromCursor(cursor: android.database.Cursor): JSONObject {
    return JSONObject().apply {
      put("report_id", cursor.getString(cursor.getColumnIndexOrThrow("report_id")))
      put("observer", cursor.getString(cursor.getColumnIndexOrThrow("observer")))
      put("timestamp", cursor.getString(cursor.getColumnIndexOrThrow("timestamp")))
      if (cursor.isNull(cursor.getColumnIndexOrThrow("latitude"))) put("latitude", JSONObject.NULL) else put(
          "latitude",
          cursor.getDouble(cursor.getColumnIndexOrThrow("latitude"))
      )
      if (cursor.isNull(cursor.getColumnIndexOrThrow("longitude"))) put("longitude", JSONObject.NULL) else put(
          "longitude",
          cursor.getDouble(cursor.getColumnIndexOrThrow("longitude"))
      )
      put("location_description", cursor.getString(cursor.getColumnIndexOrThrow("location_description")))
      put("type", cursor.getString(cursor.getColumnIndexOrThrow("type")))
      put("source_reliability", cursor.getString(cursor.getColumnIndexOrThrow("source_reliability")))
      put("notes", cursor.getString(cursor.getColumnIndexOrThrow("notes")))
      val saluteJson = cursor.getString(cursor.getColumnIndexOrThrow("salute_json"))
      if (hasSaluteContent(saluteJson)) {
        put("salute", saluteObjectFromJson(saluteJson))
      }
      put("photos", JSONArray(cursor.getString(cursor.getColumnIndexOrThrow("photos"))))
      if (isSaluteReport(this)) {
        remove("source_reliability")
      }
    }
  }

  private fun mapFromValues(values: ContentValues) = Arguments.createMap().apply {
    putString("report_id", values.getAsString("report_id"))
    putString("observer", values.getAsString("observer"))
    putString("timestamp", values.getAsString("timestamp"))
    val latitude = values.getAsDouble("latitude")
    val longitude = values.getAsDouble("longitude")
    if (latitude == null) putNull("latitude") else putDouble("latitude", latitude)
    if (longitude == null) putNull("longitude") else putDouble("longitude", longitude)
    putString("location_description", values.getAsString("location_description") ?: "")
    putString("type", values.getAsString("type"))
    putString("source_reliability", values.getAsString("source_reliability") ?: "F")
    putString("notes", values.getAsString("notes"))
    putMap("salute", saluteMapFromJson(values.getAsString("salute_json")))
    putArray("photos", jsonToArray(values.getAsString("photos")))
  }

  private fun arrayToJson(array: ReadableArray?): String {
    val json = JSONArray()
    if (array != null) {
      for (index in 0 until array.size()) {
        json.put(array.getString(index))
      }
    }
    return json.toString()
  }

  private fun saluteJsonFromReport(report: ReadableMap): String {
    if (!report.hasKey("salute") || report.isNull("salute")) {
      return "{}"
    }
    val salute = report.getMap("salute") ?: return "{}"
    return JSONObject().apply {
      put("size", stringValue(salute, "size"))
      put("activity", stringValue(salute, "activity"))
      put("location", stringValue(salute, "location"))
      put("unit", stringValue(salute, "unit"))
      put("time_observed", stringValue(salute, "time_observed"))
      put("equipment", stringValue(salute, "equipment"))
    }.toString()
  }

  private fun saluteMapFromJson(value: String?) = Arguments.createMap().apply {
    val json = JSONObject(value ?: "{}")
    putString("size", json.optString("size", ""))
    putString("activity", json.optString("activity", ""))
    putString("location", json.optString("location", ""))
    putString("unit", json.optString("unit", ""))
    putString("time_observed", json.optString("time_observed", ""))
    putString("equipment", json.optString("equipment", ""))
  }

  private fun saluteObjectFromJson(value: String?): JSONObject {
    val json = JSONObject(value ?: "{}")
    return JSONObject().apply {
      put("Size", json.optString("size", ""))
      put("Activity", json.optString("activity", ""))
      put("Location", json.optString("location", ""))
      put("Unit", json.optString("unit", ""))
      put("Time", json.optString("time_observed", ""))
      put("Equipment", json.optString("equipment", ""))
    }
  }

  private fun hasSaluteContent(value: String?): Boolean {
    val json = JSONObject(value ?: "{}")
    return listOf("size", "activity", "location", "unit", "time_observed", "equipment")
        .any { key -> json.optString(key, "").isNotBlank() }
  }

  private fun stringValue(map: ReadableMap, key: String): String {
    return if (map.hasKey(key) && !map.isNull(key)) map.getString(key) ?: "" else ""
  }

  private fun jsonToArray(value: String?) = Arguments.createArray().apply {
    val json = JSONArray(value ?: "[]")
    for (index in 0 until json.length()) {
      pushString(json.getString(index))
    }
  }

  private fun nullableDouble(map: ReadableMap, key: String): Double? {
    return if (map.hasKey(key) && !map.isNull(key)) map.getDouble(key) else null
  }

  private fun locationToMap(location: Location) = Arguments.createMap().apply {
    putDouble("latitude", location.latitude)
    putDouble("longitude", location.longitude)
  }

  private fun draftId(kind: String): String {
    val normalized = kind.trim().uppercase(Locale.US)
    if (normalized != "REPORT" && normalized != "LFI" && normalized != "SALUTE") {
      throw IllegalArgumentException("Unsupported draft type.")
    }
    return "DRAFT_$normalized"
  }

  private fun isoNow(): String {
    return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
  }

  private fun pinPrefs() = context.getSharedPreferences("field_node_security", Context.MODE_PRIVATE)

  private fun settingsPrefs() = context.getSharedPreferences("field_node_settings", Context.MODE_PRIVATE)

  private fun sha256(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
  }

  companion object {
    private const val CAMERA_CAPTURE_REQUEST = 4202
    private const val VOICE_INPUT_REQUEST = 4203
    private const val LIVE_LOCATION_TIMEOUT_MS = 10_000L
    private const val LAST_KNOWN_LOCATION_MAX_AGE_MS = 5 * 60 * 1_000L
    private const val PIN_HASH_KEY = "pin_hash_sha256"
    private const val THEME_MODE_KEY = "theme_mode"
    private const val APP_VERSION = "0.6.1"
  }
}

private class FieldNodeDatabase(context: ReactApplicationContext) :
    SQLiteOpenHelper(context, "nergalith_field_node.db", null, 3) {
  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
        """
        CREATE TABLE IF NOT EXISTS reports (
          report_id TEXT PRIMARY KEY NOT NULL,
          observer TEXT NOT NULL,
          timestamp TEXT NOT NULL,
          latitude REAL,
          longitude REAL,
          location_description TEXT NOT NULL DEFAULT '',
          type TEXT NOT NULL,
          source_reliability TEXT NOT NULL DEFAULT 'F',
          notes TEXT NOT NULL,
          salute_json TEXT NOT NULL DEFAULT '{}',
          photos TEXT NOT NULL
        )
        """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      db.execSQL("ALTER TABLE reports ADD COLUMN source_reliability TEXT NOT NULL DEFAULT 'F'")
    }
    if (oldVersion < 3) {
      db.execSQL("ALTER TABLE reports ADD COLUMN location_description TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE reports ADD COLUMN salute_json TEXT NOT NULL DEFAULT '{}'")
      migrateLegacyDrafts(db)
    }
  }

  private fun migrateLegacyDrafts(db: SQLiteDatabase) {
    db.rawQuery(
            """
            SELECT report_id, notes, timestamp
            FROM reports
            WHERE report_id IN ('DRAFT_LFI', 'DRAFT_SALUTE')
            ORDER BY timestamp DESC
            LIMIT 1
            """.trimIndent(),
            null
        )
        .use { cursor ->
          if (!cursor.moveToFirst()) {
            return
          }

          val legacyDraftId = cursor.getString(0)
          val legacyDraftJson = cursor.getString(1)
          val legacyTimestamp = cursor.getString(2)
          val unifiedDraft =
              if (legacyDraftId == "DRAFT_SALUTE") {
                unifiedDraftFromSalute(legacyDraftJson, db)
              } else {
                unifiedDraftFromLfi(legacyDraftJson)
              }

          val values = ContentValues().apply {
            put("report_id", "DRAFT_REPORT")
            put("observer", "")
            put("timestamp", legacyTimestamp)
            put("latitude", null as Double?)
            put("longitude", null as Double?)
            put("location_description", "")
            put("type", "Other")
            put("source_reliability", "F")
            put("notes", unifiedDraft.toString())
            put("salute_json", "{}")
            put("photos", "[]")
          }
          db.insertWithOnConflict("reports", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }

    db.delete("reports", "report_id IN (?, ?)", arrayOf("DRAFT_LFI", "DRAFT_SALUTE"))
  }

  private fun unifiedDraftFromLfi(value: String): JSONObject {
    val draft = JSONObject(value)
    draft.put("location_description", draft.optString("location_description", ""))
    draft.put("source_reliability", draft.optString("source_reliability", "F"))
    draft.put("salute", emptySaluteJson())
    if (!draft.has("photos")) {
      draft.put("photos", JSONArray())
    }
    return draft
  }

  private fun unifiedDraftFromSalute(value: String, db: SQLiteDatabase): JSONObject {
    val draft = JSONObject(value)
    return JSONObject().apply {
      put("report_id", nextFrDraftId(db, draft.optString("report_id")))
      put("observer", draft.optString("observer", ""))
      put("timestamp", draft.optString("timestamp", isoNow()))
      put("latitude", if (draft.isNull("latitude")) JSONObject.NULL else draft.optDouble("latitude"))
      put("longitude", if (draft.isNull("longitude")) JSONObject.NULL else draft.optDouble("longitude"))
      put("location_description", "")
      put("type", "Activity")
      put("source_reliability", "F")
      put("notes", "")
      put("photos", draft.optJSONArray("photos") ?: JSONArray())
      put(
          "salute",
          JSONObject().apply {
            put("size", draft.optString("size", ""))
            put("activity", draft.optString("activity", ""))
            put("location", draft.optString("location", ""))
            put("unit", draft.optString("unit", ""))
            put("time_observed", draft.optString("time_observed", ""))
            put("equipment", draft.optString("equipment", ""))
          }
      )
    }
  }

  private fun nextFrDraftId(db: SQLiteDatabase, existingId: String): String {
    if (existingId.startsWith("FR-")) {
      return existingId
    }
    db.rawQuery(
            "SELECT report_id FROM reports WHERE report_id LIKE 'FR-%' AND report_id NOT LIKE 'DRAFT_%' ORDER BY report_id DESC LIMIT 1",
            null
        )
        .use { cursor ->
          val next =
              if (cursor.moveToFirst()) {
                val lastNumber = cursor.getString(0).removePrefix("FR-").toIntOrNull() ?: 0
                lastNumber + 1
              } else {
                1
              }
          return String.format(Locale.US, "FR-%04d", next)
        }
  }

  private fun emptySaluteJson(): JSONObject {
    return JSONObject().apply {
      put("size", "")
      put("activity", "")
      put("location", "")
      put("unit", "")
      put("time_observed", "")
      put("equipment", "")
    }
  }

  private fun isoNow(): String {
    return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
  }
}
