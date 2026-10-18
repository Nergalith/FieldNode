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
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import com.facebook.react.modules.core.DeviceEventManagerModule
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.RandomAccessFile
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
  @Volatile private var stopRecordingRequested = false
  private var recordingThread: Thread? = null
  private var activeRecorder: AudioRecord? = null
  private var stopRecordingPromise: Promise? = null

  init {
    context.addActivityEventListener(this)
  }

  override fun getName(): String = "FieldNodeNative"

  @ReactMethod
  fun addListener(eventName: String) = Unit

  @ReactMethod
  fun removeListeners(count: Int) = Unit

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
  fun startSourceRecording(reportId: String, promise: Promise) {
    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      promise.reject("MICROPHONE_PERMISSION", "Microphone permission has not been granted.")
      return
    }
    if (recordingThread != null) {
      promise.reject("RECORDING_BUSY", "A source recording is already active.")
      return
    }

    stopRecordingRequested = false
    val filename = nextSourceAudioFilename(reportId)
    val audioFile = File(sourceAudioDir(), filename)
    recordingThread = Thread {
      recordAndTranscribe(audioFile, promise)
    }.apply {
      name = "FieldNodeVoskRecorder"
      start()
    }
  }

  @ReactMethod
  fun stopSourceRecording(promise: Promise) {
    if (recordingThread == null) {
      promise.reject("NO_RECORDING", "No source recording is active.")
      return
    }
    if (stopRecordingPromise != null) {
      promise.reject("STOP_BUSY", "The recording is already stopping.")
      return
    }
    stopRecordingPromise = promise
    stopRecordingRequested = true
    runCatching { activeRecorder?.stop() }
  }

  @ReactMethod
  fun deleteSourceAudio(filename: String, promise: Promise) {
    try {
      val safeName = sanitizeFileName(filename)
      promise.resolve(safeName.isBlank() || !File(sourceAudioDir(), safeName).exists() || File(sourceAudioDir(), safeName).delete())
    } catch (error: Exception) {
      promise.reject("AUDIO_DELETE_FAILED", error.message, error)
    }
  }

  private fun nextSourceAudioFilename(reportId: String): String {
    val prefix = "source_${sanitizeFileName(reportId)}_"
    val next = sourceAudioDir().listFiles()
        ?.mapNotNull { file ->
          file.name.takeIf { it.startsWith(prefix) && it.endsWith(".wav") }
              ?.removePrefix(prefix)?.removeSuffix(".wav")?.toIntOrNull()
        }
        ?.maxOrNull()?.plus(1) ?: 1
    return "$prefix${next.toString().padStart(3, '0')}.wav"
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
        put("operator_notes", stringValue(report, "operator_notes"))
        put("source_statement", stringValue(report, "source_statement"))
        put("source_audio", sourceAudioToJson(if (report.hasKey("source_audio") && !report.isNull("source_audio")) report.getArray("source_audio") else null))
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
      val db = dbHelper.writableDatabase
      val sourceAudio = db.rawQuery("SELECT source_audio FROM reports WHERE report_id = ? LIMIT 1", arrayOf(reportId)).use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
      }
      val count = db.delete("reports", "report_id = ?", arrayOf(reportId))
      val audioFiles = normalizeSourceAudioJson(sourceAudio)
      for (index in 0 until audioFiles.length()) {
        File(sourceAudioDir(), sanitizeFileName(audioFiles.optString(index))).delete()
      }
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
      deleteDirectoryContents(sourceAudioDir())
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
  }

  override fun onNewIntent(intent: Intent) = Unit

  private fun ensureDirectories() {
    photoDir().mkdirs()
    sourceAudioDir().mkdirs()
  }

  private fun photoDir(): File = File(context.filesDir, "photos")

  private fun sourceAudioDir(): File = File(context.filesDir, "source_audio")

  private fun voskModelDir(): File = File(context.filesDir, "vosk/$VOSK_MODEL_NAME")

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

  private fun recordAndTranscribe(audioFile: File, startPromise: Promise) {
    var model: Model? = null
    var recognizer: Recognizer? = null
    var audio: RandomAccessFile? = null
    var started = false
    var pcmBytes = 0L
    val transcript = mutableListOf<String>()
    var transcriptionError: String? = null
    try {
      try {
        ensureVoskModel()
        model = Model(voskModelDir().absolutePath)
        recognizer = Recognizer(model, SOURCE_SAMPLE_RATE.toFloat())
      } catch (error: Exception) {
        transcriptionError = error.message ?: "Offline transcription could not be initialized."
        runCatching { recognizer?.close() }
        runCatching { model?.close() }
        recognizer = null
        model = null
      }
      val minBuffer = AudioRecord.getMinBufferSize(
          SOURCE_SAMPLE_RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT
      )
      if (minBuffer <= 0) throw IllegalStateException("Unable to allocate an audio buffer.")
      val bufferSize = maxOf(minBuffer, 8192)
      val recorder = AudioRecord(
          MediaRecorder.AudioSource.VOICE_RECOGNITION,
          SOURCE_SAMPLE_RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          bufferSize
      )
      if (recorder.state != AudioRecord.STATE_INITIALIZED) {
        recorder.release()
        throw IllegalStateException("The microphone could not be initialized.")
      }
      activeRecorder = recorder
      audioFile.parentFile?.mkdirs()
      audio = RandomAccessFile(audioFile, "rw").apply {
        setLength(0)
        write(ByteArray(WAV_HEADER_SIZE))
      }
      recorder.startRecording()
      started = true
      startPromise.resolve(true)

      val buffer = ByteArray(bufferSize)
      while (!stopRecordingRequested) {
        val count = recorder.read(buffer, 0, buffer.size)
        if (count > 0) {
          audio.write(buffer, 0, count)
          pcmBytes += count
          if (recognizer != null) {
            try {
              if (recognizer.acceptWaveForm(buffer, count)) {
                recognizedText(recognizer.result).takeIf { it.isNotBlank() }?.let(transcript::add)
              }
            } catch (error: Exception) {
              transcriptionError = error.message ?: "Offline transcription failed."
              runCatching { recognizer.close() }
              recognizer = null
            }
          }
        } else if (count != AudioRecord.ERROR_INVALID_OPERATION) {
          throw IllegalStateException("Microphone recording failed with code $count.")
        }
      }

      writeWavHeader(audio, pcmBytes)
      if (recognizer != null) {
        try {
          recognizedText(recognizer.finalResult).takeIf { it.isNotBlank() }?.let(transcript::add)
        } catch (error: Exception) {
          transcriptionError = error.message ?: "Offline transcription could not be finalized."
        }
      }
      stopRecordingPromise?.resolve(recordingResult(audioFile, transcript, transcriptionError))
    } catch (error: Exception) {
      if (!started) {
        audioFile.delete()
        startPromise.reject("VOSK_START_FAILED", "Offline transcription could not start: ${error.message}", error)
      } else {
        val audioPreserved = pcmBytes > 0 && runCatching {
          audio?.let { writeWavHeader(it, pcmBytes) }
          true
        }.getOrDefault(false)
        if (!audioPreserved) audioFile.delete()
        val message = "Recording stopped unexpectedly: ${error.message ?: "audio capture failed."}"
        val pendingStop = stopRecordingPromise
        if (pendingStop != null && audioPreserved) {
          pendingStop.resolve(recordingResult(audioFile, transcript, message))
        } else if (pendingStop != null) {
          pendingStop.reject("SOURCE_RECORDING_FAILED", message, error)
        } else {
          emitRecordingFailure(message, if (audioPreserved) audioFile.name else null, audioPreserved)
        }
      }
    } finally {
      runCatching { activeRecorder?.stop() }
      runCatching { activeRecorder?.release() }
      activeRecorder = null
      runCatching { audio?.close() }
      runCatching { recognizer?.close() }
      runCatching { model?.close() }
      stopRecordingPromise = null
      recordingThread = null
      stopRecordingRequested = false
    }
  }

  private fun recordingResult(
      audioFile: File,
      transcript: List<String>,
      warning: String?
  ) = Arguments.createMap().apply {
    putString("text", transcript.joinToString(" ").trim())
    putString("filename", audioFile.name)
    putBoolean("transcriptionSucceeded", warning == null)
    putString("warning", warning ?: "")
  }

  private fun emitRecordingFailure(message: String, filename: String?, audioPreserved: Boolean) {
    val event = Arguments.createMap().apply {
      putString("message", message)
      if (filename == null) putNull("filename") else putString("filename", filename)
      putBoolean("audioPreserved", audioPreserved)
    }
    context.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
        .emit("FieldNodeSourceRecordingFailed", event)
  }

  private fun recognizedText(resultJson: String): String {
    return runCatching { JSONObject(resultJson).optString("text", "") }.getOrDefault("").trim()
  }

  private fun writeWavHeader(file: RandomAccessFile, pcmBytes: Long) {
    val totalLength = pcmBytes + 36
    val byteRate = SOURCE_SAMPLE_RATE * 2
    file.seek(0)
    file.writeBytes("RIFF")
    writeLittleEndianInt(file, totalLength.toInt())
    file.writeBytes("WAVEfmt ")
    writeLittleEndianInt(file, 16)
    writeLittleEndianShort(file, 1)
    writeLittleEndianShort(file, 1)
    writeLittleEndianInt(file, SOURCE_SAMPLE_RATE)
    writeLittleEndianInt(file, byteRate)
    writeLittleEndianShort(file, 2)
    writeLittleEndianShort(file, 16)
    file.writeBytes("data")
    writeLittleEndianInt(file, pcmBytes.toInt())
  }

  private fun writeLittleEndianInt(file: RandomAccessFile, value: Int) {
    file.write(byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte()))
  }

  private fun writeLittleEndianShort(file: RandomAccessFile, value: Int) {
    file.write(byteArrayOf(value.toByte(), (value shr 8).toByte()))
  }

  private fun ensureVoskModel() {
    val destination = voskModelDir()
    val marker = File(destination, ".complete")
    if (marker.exists()) return
    if (destination.exists()) deleteDirectoryContents(destination)
    destination.mkdirs()
    copyAssetDirectory(VOSK_ASSET_MODEL, destination)
    marker.writeText(VOSK_MODEL_NAME)
  }

  private fun copyAssetDirectory(assetPath: String, destination: File) {
    val children = context.assets.list(assetPath) ?: emptyArray()
    if (children.isEmpty()) {
      context.assets.open(assetPath).use { input -> destination.outputStream().use(input::copyTo) }
      return
    }
    destination.mkdirs()
    children.forEach { child ->
      val childAsset = "$assetPath/$child"
      val childDestination = File(destination, child)
      val grandchildren = context.assets.list(childAsset) ?: emptyArray()
      if (grandchildren.isEmpty()) {
        context.assets.open(childAsset).use { input -> childDestination.outputStream().use(input::copyTo) }
      } else {
        copyAssetDirectory(childAsset, childDestination)
      }
    }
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
    val exportReport = enrichReportForExport(report)
    val attachments = inspectExportAttachments(exportReport)
    if (attachments.missingFiles.length() > 0) {
      exportReport.put("export_warnings", attachments.missingFiles)
    }

    ZipOutputStream(BufferedOutputStream(output)).use { zip ->
      zip.setMethod(ZipOutputStream.DEFLATED)

      zip.putNextEntry(ZipEntry("manifest.json"))
      zip.write(exportManifest(exportReport, attachments).toString(2).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("$folderPrefix"))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("${folderPrefix}report.json"))
      zip.write(exportReport.toString(2).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("${folderPrefix}report.txt"))
      zip.write(humanReadableReport(exportReport, attachments).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      attachments.photos.forEach { (photoName, source) ->
        zip.putNextEntry(ZipEntry("$folderPrefix$photoName"))
        FileInputStream(source).use { input -> input.copyTo(zip) }
        zip.closeEntry()
      }

      attachments.sourceAudio.forEach { (audioName, source) ->
        zip.putNextEntry(ZipEntry("${folderPrefix}source_audio/$audioName"))
        FileInputStream(source).use { input -> input.copyTo(zip) }
        zip.closeEntry()
      }
    }

    return attachments.photos.size
  }

  private data class ExportAttachments(
      val photos: List<Pair<String, File>>,
      val sourceAudio: List<Pair<String, File>>,
      val missingFiles: JSONArray
  )

  private fun inspectExportAttachments(report: JSONObject): ExportAttachments {
    val includedPhotos = mutableListOf<Pair<String, File>>()
    val includedAudio = mutableListOf<Pair<String, File>>()
    val missing = JSONArray()

    val photos = report.optJSONArray("photos") ?: JSONArray()
    for (index in 0 until photos.length()) {
      val name = sanitizeFileName(photoFileName(photos.opt(index)))
      if (name.isBlank()) continue
      val file = File(photoDir(), name)
      if (file.exists() && file.isFile) includedPhotos.add(name to file)
      else missing.put("Missing photo not included: $name")
    }

    val sourceAudio = report.optJSONArray("source_audio") ?: JSONArray()
    for (index in 0 until sourceAudio.length()) {
      val name = sanitizeFileName(sourceAudio.optString(index, ""))
      if (name.isBlank()) continue
      val file = File(sourceAudioDir(), name)
      if (file.exists() && file.isFile) includedAudio.add(name to file)
      else missing.put("Missing source audio not included: $name")
    }
    return ExportAttachments(includedPhotos, includedAudio, missing)
  }

  private fun enrichReportForExport(report: JSONObject): JSONObject {
    val copy = JSONObject(report.toString())
    val legacySalute = isSaluteReport(copy)
    val format = if (legacySalute) "SALUTE" else "FIELD_NODE"
    copy.put("report_format", format)
    copy.put("schema_version", if (legacySalute) 1 else 4)
    copy.put("app_version", APP_VERSION)
    copy.put("photos", normalizePhotoJsonArray(copy.optJSONArray("photos")))
    copy.put("source_audio", normalizeSourceAudioJson(copy.opt("source_audio")))
    if (legacySalute) {
      copy.put("salute", saluteObject(copy.optString("notes", "")))
    } else if (!copy.has("salute")) {
      copy.remove("salute")
    }
    return copy
  }

  private fun humanReadableReport(report: JSONObject, attachments: ExportAttachments): String {
    val output = StringBuilder()
    fun section(title: String, value: String) {
      output.append(title).append(":\n")
      output.append(value.ifBlank { "Not provided" }).append("\n\n")
    }

    output.append("FIELD NODE REPORT\n")
    output.append("Report ID: ").append(report.optString("report_id")).append('\n')
    output.append("Observer: ").append(report.optString("observer")).append('\n')
    output.append("Date/Time: ").append(report.optString("timestamp")).append('\n')
    output.append("Report Type: ").append(report.optString("type")).append('\n')
    output.append("Source Reliability: ").append(report.optString("source_reliability", "F")).append('\n')
    output.append("Location Description: ").append(report.optString("location_description")).append('\n')
    if (!report.isNull("latitude") && !report.isNull("longitude")) {
      output.append("Coordinates: ").append(report.optDouble("latitude")).append(", ").append(report.optDouble("longitude")).append('\n')
    }
    output.append('\n')

    section("OPERATOR NOTES", report.optString("operator_notes", ""))
    section("SOURCE STATEMENT", report.optString("source_statement", ""))
    if (report.optString("notes", "").isNotBlank()) section("LEGACY NOTES", report.optString("notes"))

    report.optJSONObject("salute")?.let { salute ->
      output.append("SALUTE:\n")
      listOf(
          "Size" to "size",
          "Activity" to "activity",
          "Location" to "location",
          "Unit" to "unit",
          "Time" to "time_observed",
          "Equipment" to "equipment"
      ).forEach { (label, key) ->
        val value = salute.optString(key, salute.optString(label, ""))
        output.append(label).append(": ").append(value.ifBlank { "Not provided" }).append('\n')
      }
      output.append('\n')
    }

    output.append("PHOTOS:\n")
    val photos = report.optJSONArray("photos") ?: JSONArray()
    if (photos.length() == 0) {
      output.append("None\n")
    } else {
      for (index in 0 until photos.length()) {
        val photo = photos.optJSONObject(index) ?: continue
        val photoName = photo.optString("filename")
        output.append(index + 1).append(". ").append(photoName)
        val caption = photo.optString("caption")
        if (caption.isNotBlank()) output.append(" — ").append(caption)
        if (attachments.photos.none { it.first == sanitizeFileName(photoName) }) {
          output.append(" [MISSING - NOT INCLUDED]")
        }
        output.append('\n')
      }
    }
    output.append("\nSOURCE AUDIO:\n")
    val sourceAudio = report.optJSONArray("source_audio") ?: JSONArray()
    if (sourceAudio.length() == 0) {
      output.append("None\n")
    } else {
      for (index in 0 until sourceAudio.length()) {
        val audioName = sourceAudio.optString(index)
        output.append(index + 1).append(". source_audio/").append(audioName)
        if (attachments.sourceAudio.none { it.first == sanitizeFileName(audioName) }) {
          output.append(" [MISSING - NOT INCLUDED]")
        }
        output.append('\n')
      }
    }
    return output.toString()
  }

  private fun exportManifest(report: JSONObject, attachments: ExportAttachments): JSONObject {
    return JSONObject().apply {
      put("report_id", report.optString("report_id"))
      put("timestamp", report.optString("timestamp"))
      put("format", report.optString("report_format"))
      put("photo_count", attachments.photos.size)
      put("source_audio_count", attachments.sourceAudio.size)
      if (attachments.missingFiles.length() > 0) put("export_warnings", attachments.missingFiles)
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
    putString("operator_notes", cursor.getString(cursor.getColumnIndexOrThrow("operator_notes")))
    putString("source_statement", cursor.getString(cursor.getColumnIndexOrThrow("source_statement")))
    val audioColumn = cursor.getColumnIndexOrThrow("source_audio")
    putArray("source_audio", sourceAudioToWritableArray(if (cursor.isNull(audioColumn)) null else cursor.getString(audioColumn)))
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
      put("operator_notes", cursor.getString(cursor.getColumnIndexOrThrow("operator_notes")))
      put("source_statement", cursor.getString(cursor.getColumnIndexOrThrow("source_statement")))
      val audioColumn = cursor.getColumnIndexOrThrow("source_audio")
      put("source_audio", normalizeSourceAudioJson(if (cursor.isNull(audioColumn)) null else cursor.getString(audioColumn)))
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
    putString("operator_notes", values.getAsString("operator_notes") ?: "")
    putString("source_statement", values.getAsString("source_statement") ?: "")
    putArray("source_audio", sourceAudioToWritableArray(values.getAsString("source_audio")))
    putMap("salute", saluteMapFromJson(values.getAsString("salute_json")))
    putArray("photos", jsonToArray(values.getAsString("photos")))
  }

  private fun arrayToJson(array: ReadableArray?): String {
    val json = JSONArray()
    if (array != null) {
      for (index in 0 until array.size()) {
        when (array.getType(index)) {
          ReadableType.String -> json.put(photoJsonObject(array.getString(index) ?: "", ""))
          ReadableType.Map -> {
            val photo = array.getMap(index) ?: continue
            json.put(
                photoJsonObject(
                    stringValue(photo, "filename"),
                    stringValue(photo, "caption")
                )
            )
          }
          else -> Unit
        }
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

  private fun nullableString(map: ReadableMap, key: String): String? {
    return if (map.hasKey(key) && !map.isNull(key)) map.getString(key) else null
  }

  private fun sourceAudioToJson(array: ReadableArray?): String {
    val json = JSONArray()
    if (array != null) {
      for (index in 0 until array.size()) {
        if (array.getType(index) == ReadableType.String) {
          sanitizeFileName(array.getString(index) ?: "").takeIf { it.isNotBlank() }?.let(json::put)
        }
      }
    }
    return json.toString()
  }

  private fun normalizeSourceAudioJson(value: Any?): JSONArray {
    val normalized = JSONArray()
    when (value) {
      is JSONArray -> {
        for (index in 0 until value.length()) {
          sanitizeFileName(value.optString(index, "")).takeIf { it.isNotBlank() }?.let(normalized::put)
        }
      }
      is String -> {
        val trimmed = value.trim()
        if (trimmed.startsWith("[")) {
          runCatching { JSONArray(trimmed) }.getOrNull()?.let { return normalizeSourceAudioJson(it) }
        } else {
          sanitizeFileName(trimmed).takeIf { it.isNotBlank() }?.let(normalized::put)
        }
      }
    }
    return normalized
  }

  private fun sourceAudioToWritableArray(value: String?) = Arguments.createArray().apply {
    val json = normalizeSourceAudioJson(value)
    for (index in 0 until json.length()) pushString(json.optString(index))
  }

  private fun jsonToArray(value: String?) = Arguments.createArray().apply {
    val json = normalizePhotoJsonArray(JSONArray(value ?: "[]"))
    for (index in 0 until json.length()) {
      val photo = json.optJSONObject(index) ?: continue
      pushMap(
          Arguments.createMap().apply {
            putString("filename", photo.optString("filename", ""))
            putString("caption", photo.optString("caption", ""))
          }
      )
    }
  }

  private fun normalizePhotoJsonArray(value: JSONArray?): JSONArray {
    val normalized = JSONArray()
    val photos = value ?: return normalized
    for (index in 0 until photos.length()) {
      val item = photos.opt(index)
      val photo =
          when (item) {
            is JSONObject -> {
              photoJsonObject(
                  item.optString("filename", ""),
                  item.optString("caption", "")
              )
            }
            is String -> photoJsonObject(item, "")
            else -> photoJsonObject("", "")
          }
      if (photo.optString("filename").isNotBlank()) {
        normalized.put(photo)
      }
    }
    return normalized
  }

  private fun photoJsonObject(filename: String, caption: String): JSONObject {
    return JSONObject().apply {
      put("filename", filename)
      put("caption", caption)
    }
  }

  private fun photoFileName(value: Any?): String {
    return when (value) {
      is JSONObject -> value.optString("filename", "")
      is String -> value
      else -> ""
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
    private const val SOURCE_SAMPLE_RATE = 16_000
    private const val WAV_HEADER_SIZE = 44
    private const val VOSK_MODEL_NAME = "vosk-model-small-en-us-0.15"
    private const val VOSK_ASSET_MODEL = "model-en-us"
    private const val LIVE_LOCATION_TIMEOUT_MS = 10_000L
    private const val LAST_KNOWN_LOCATION_MAX_AGE_MS = 5 * 60 * 1_000L
    private const val PIN_HASH_KEY = "pin_hash_sha256"
    private const val THEME_MODE_KEY = "theme_mode"
    private const val APP_VERSION = "0.6.5"
  }
}

private class FieldNodeDatabase(context: ReactApplicationContext) :
    SQLiteOpenHelper(context, "nergalith_field_node.db", null, 4) {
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
          operator_notes TEXT NOT NULL DEFAULT '',
          source_statement TEXT NOT NULL DEFAULT '',
          source_audio TEXT,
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
    if (oldVersion < 4) {
      db.execSQL("ALTER TABLE reports ADD COLUMN operator_notes TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE reports ADD COLUMN source_statement TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE reports ADD COLUMN source_audio TEXT")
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
