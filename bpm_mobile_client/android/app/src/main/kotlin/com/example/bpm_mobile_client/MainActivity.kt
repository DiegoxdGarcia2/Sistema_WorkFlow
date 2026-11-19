package com.example.bpm_mobile_client

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : FlutterActivity() {
    companion object {
        private const val CHANNEL_NAME = "com.smartflow.bpm/native_push"
        private const val DOC_VIEWER_CHANNEL_NAME = "com.smartflow.bpm/document_viewer"
        private const val PUSH_CHANNEL_ID = "smartflow_push_channel"
        private const val EXTRA_NOTIF_TAP = "smartflow_notif_tap"
        private const val EXTRA_TRAMITE_ID = "tramiteId"
        private const val EXTRA_TYPE = "type"
    }

    private val notificationIdGenerator = AtomicInteger((System.currentTimeMillis() % 100000).toInt())
    private var pushChannel: MethodChannel? = null
    private var docViewerChannel: MethodChannel? = null
    private var pendingTapData: Map<String, String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensurePushChannel()
        captureTapFromIntent(intent)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        pushChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL_NAME)
        pushChannel?.setMethodCallHandler { call, result ->
            when (call.method) {
                "ensureChannel" -> {
                    ensurePushChannel()
                    result.success(true)
                }
                "getInitialTap" -> {
                    val data = pendingTapData
                    pendingTapData = null
                    result.success(data)
                }
                "showNotification" -> {
                    val title = call.argument<String>("title") ?: "Actualización de Trámite"
                    val body = call.argument<String>("body") ?: "Tu trámite ha cambiado de estado."
                    val type = call.argument<String>("type") ?: "TRAMITE_ACTUALIZADO"
                    val tramiteId = call.argument<String>("tramiteId") ?: ""
                    val shown = showSystemNotification(
                        title = title,
                        body = body,
                        type = type,
                        tramiteId = tramiteId
                    )
                    result.success(shown)
                }
                else -> result.notImplemented()
            }
        }

        docViewerChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, DOC_VIEWER_CHANNEL_NAME)
        docViewerChannel?.setMethodCallHandler { call, result ->
            when (call.method) {
                "openFileBytes" -> {
                    val bytes = call.argument<ByteArray>("bytes")
                    val fileName = call.argument<String>("fileName") ?: "documento"
                    val mimeType = call.argument<String>("mimeType") ?: "application/octet-stream"
                    val fallbackUrl = call.argument<String>("fallbackUrl")
                    if (bytes == null || bytes.isEmpty()) {
                        result.success(openExternalUrl(fallbackUrl))
                    } else {
                        result.success(
                            openFileBytesNative(
                                bytes = bytes,
                                fileName = fileName,
                                mimeType = mimeType,
                                fallbackUrl = fallbackUrl
                            )
                        )
                    }
                }
                "openUrl" -> {
                    val url = call.argument<String>("url")
                    result.success(openExternalUrl(url))
                }
                else -> result.notImplemented()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_NOTIF_TAP, false)) {
            val tramiteId = intent.getStringExtra(EXTRA_TRAMITE_ID) ?: ""
            val type = intent.getStringExtra(EXTRA_TYPE) ?: ""
            val payload = mapOf(
                EXTRA_TRAMITE_ID to tramiteId,
                EXTRA_TYPE to type
            )
            if (pushChannel != null) {
                pushChannel?.invokeMethod("onNotificationTap", payload)
            } else {
                pendingTapData = payload
            }
        }
    }

    private fun captureTapFromIntent(intent: Intent?) {
        if (intent != null && intent.getBooleanExtra(EXTRA_NOTIF_TAP, false)) {
            val tramiteId = intent.getStringExtra(EXTRA_TRAMITE_ID) ?: ""
            val type = intent.getStringExtra(EXTRA_TYPE) ?: ""
            pendingTapData = mapOf(
                EXTRA_TRAMITE_ID to tramiteId,
                EXTRA_TYPE to type
            )
        }
    }

    private fun ensurePushChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val channel = NotificationChannel(
                PUSH_CHANNEL_ID,
                "Notificaciones SmartFlow BPM",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alertas en tiempo real sobre avances, documentos requeridos y estados de tus trámites."
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 220, 120, 220)
                enableLights(true)
                lightColor = Color.parseColor("#EA580C")
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
                setSound(soundUri, audioAttributes)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun showSystemNotification(
        title: String,
        body: String,
        type: String,
        tramiteId: String
    ): Boolean {
        ensurePushChannel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                return false
            }
        }

        val notifId = notificationIdGenerator.incrementAndGet()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NOTIF_TAP, true)
            putExtra(EXTRA_TRAMITE_ID, tramiteId)
            putExtra(EXTRA_TYPE, type)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            notifId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val largeIcon = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)

        val builder = NotificationCompat.Builder(this, PUSH_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setLargeIcon(largeIcon)
            .setColor(ContextCompat.getColor(this, R.color.smartflow_orange))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        NotificationManagerCompat.from(this).notify(notifId, builder.build())
        return true
    }

    private fun openFileBytesNative(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        fallbackUrl: String?
    ): Boolean {
        return try {
            val rawName = fileName.substringAfterLast('/').substringAfterLast('\\')
            val sanitized = rawName
                .replace("..", "_")
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .trim()
                .ifEmpty { "documento_smartflow" }

            val docsDir = File(cacheDir, "smartflow_docs").apply {
                if (!exists()) mkdirs()
            }
            val targetFile = File(docsDir, sanitized)
            targetFile.writeBytes(bytes)

            val contentUri = FileProvider.getUriForFile(
                this,
                "$packageName.smartflow.fileprovider",
                targetFile
            )

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(viewIntent)
            true
        } catch (_: ActivityNotFoundException) {
            openExternalUrl(fallbackUrl)
        } catch (_: Exception) {
            openExternalUrl(fallbackUrl)
        }
    }

    private fun openExternalUrl(url: String?): Boolean {
        val cleanUrl = url?.trim().orEmpty()
        if (cleanUrl.isEmpty()) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
