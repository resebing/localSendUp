package org.localsend.localsend_app

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodChannel

private const val TAG = "ReceiverService"
private const val ENGINE_ID = "localsend_receiver"
private const val RECEIVER_CHANNEL = "org.localsend.localsend_app/receiver"
private const val NOTIFICATION_CHANNEL_SERVICE = "localsend_receiver"
private const val NOTIFICATION_CHANNEL_REQUESTS = "localsend_requests"
private const val NOTIFICATION_CHANNEL_RECEIVED = "localsend_received"
private const val NOTIFICATION_ID_SERVICE = 53317
private const val NOTIFICATION_ID_REQUEST = 53318
private const val NOTIFICATION_ID_RECEIVED = 53319
private const val ACTION_QUIT = "org.localsend.localsend_app.action.QUIT"
private const val ACTION_ACCEPT = "org.localsend.localsend_app.action.ACCEPT"
private const val ACTION_DECLINE = "org.localsend.localsend_app.action.DECLINE"
private const val ACTION_COPY = "org.localsend.localsend_app.action.COPY"
private const val EXTRA_TEXT = "text"
private const val MAX_NOTIFICATION_TEXT = 180
private const val MAX_CLIPBOARD_TEXT = 100_000
private const val PHASE_IDLE = "idle"
private const val PHASE_WAITING = "waiting"
private const val PHASE_RECEIVING = "receiving"
private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L

const val ACTION_OPEN_HISTORY = "org.localsend.localsend_app.action.OPEN_HISTORY"
const val ACTION_SEND_CLIPBOARD = "org.localsend.localsend_app.action.SEND_CLIPBOARD"

/// Keeps the receive server running after the activity is gone.
///
/// This service owns the Flutter engine. It can start Dart without a view, so
/// the server can come up at boot or after an update. [MainActivity] attaches
/// to the same engine. Quit stops the service and ends the process.
class ReceiverService : Service() {

    companion object {
        var activityAttached = false
        var shareIntentReady = false

        private var running = false
        private var launchAction: String? = null

        fun engine(context: Context): FlutterEngine {
            FlutterEngineCache.getInstance().get(ENGINE_ID)?.let { return it }
            val engine = FlutterEngine(context.applicationContext)
            installHeadlessChannels(context.applicationContext, engine)
            engine.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
            FlutterEngineCache.getInstance().put(ENGINE_ID, engine)
            return engine
        }

        fun destroyEngine() {
            shareIntentReady = false
            val cache = FlutterEngineCache.getInstance()
            val engine = cache.get(ENGINE_ID)
            cache.remove(ENGINE_ID)
            engine?.destroy()
        }

        fun setLaunchAction(intent: Intent?) {
            val action = intent?.action
            if (action != ACTION_OPEN_HISTORY && action != ACTION_SEND_CLIPBOARD) {
                return
            }
            launchAction = action
            FlutterEngineCache.getInstance().get(ENGINE_ID)?.let {
                MethodChannel(it.dartExecutor.binaryMessenger, RECEIVER_CHANNEL).invokeMethod("launchAction", null)
            }
        }

        fun start(context: Context) {
            if (!ReceiverSettings.get(context, ReceiverSettings.BACKGROUND)) {
                return
            }
            try {
                context.startForegroundService(Intent(context, ReceiverService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start the receiver service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ReceiverService::class.java))
        }

        fun installHeadlessChannels(context: Context, engine: FlutterEngine) {
            val contextMethods = ContextMethods(context)
            MethodChannel(engine.dartExecutor.binaryMessenger, LOCALSEND_CHANNEL).setMethodCallHandler { call, result ->
                when (call.method) {
                    "shareIntentReady" -> {
                        shareIntentReady = true
                        result.success(null)
                    }
                    "requestLocalNetworkPermission" -> result.success(contextMethods.hasLocalNetworkPermission())
                    "requestNotificationPermission" -> result.success(contextMethods.hasNotificationPermission())
                    else -> if (!contextMethods.handle(call, result)) {
                        result.error("NO_ACTIVITY", "${call.method} needs the app to be open", null)
                    }
                }
            }
            installReceiverChannel(context, engine)
        }

        fun installReceiverChannel(context: Context, engine: FlutterEngine) {
            MethodChannel(engine.dartExecutor.binaryMessenger, RECEIVER_CHANNEL).setMethodCallHandler { call, result ->
                when (call.method) {
                    "notifyIncomingRequest" -> {
                        notifyIncomingRequest(
                            context,
                            call.argument<String>("title") ?: "LocalSend",
                            call.argument<String>("text") ?: "",
                            call.argument<String>("message"),
                        )
                        result.success(null)
                    }
                    "sessionPhase" -> {
                        onSessionPhase(context, call.argument<String>("phase") ?: PHASE_IDLE)
                        result.success(null)
                    }
                    "notifyReceived" -> {
                        notifyReceived(
                            context,
                            call.argument<String>("title") ?: "LocalSend",
                            call.argument<String>("text") ?: "",
                        )
                        result.success(null)
                    }
                    "getSettings" -> result.success(ReceiverSettings.all(context))
                    "setSetting" -> {
                        val key = call.argument<String>("key")
                        val value = call.argument<Boolean>("value")
                        if (key == null || value == null || !ReceiverSettings.isKnown(key)) {
                            result.error("INVALID_ARGUMENT", "Unknown setting", null)
                        } else {
                            ReceiverSettings.set(context, key, value)
                            applySetting(context, key, value)
                            result.success(null)
                        }
                    }
                    "takeLaunchAction" -> {
                        result.success(launchAction)
                        launchAction = null
                    }
                    "isIgnoringBatteryOptimizations" -> result.success(isIgnoringBatteryOptimizations(context))
                    "requestIgnoreBatteryOptimizations" -> {
                        requestIgnoreBatteryOptimizations(context)
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            }
        }

        private fun notifyIncomingRequest(context: Context, title: String, text: String, message: String?) {
            if (activityAttached && MainActivity.resumed) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            createChannels(context, manager)
            val safeTitle = sanitize(title, 80)
            val safeText = sanitize(text, MAX_NOTIFICATION_TEXT)
            val builder = Notification.Builder(context, NOTIFICATION_CHANNEL_REQUESTS)
                .setSmallIcon(R.drawable.ic_stat_receiver)
                .setContentTitle(safeTitle)
                .setContentText(safeText)
                .setStyle(Notification.BigTextStyle().bigText(safeText))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
            val clipboardText = message?.take(MAX_CLIPBOARD_TEXT)
            if (!clipboardText.isNullOrEmpty()) {
                builder.addAction(action(context, R.string.request_copy, ACTION_COPY, 4, clipboardText))
            }
            if (ReceiverSettings.get(context, ReceiverSettings.REQUEST_ACTIONS)) {
                builder.addAction(action(context, R.string.request_accept, ACTION_ACCEPT, 2, null))
                builder.addAction(action(context, R.string.request_decline, ACTION_DECLINE, 3, null))
            }
            manager.notify(NOTIFICATION_ID_REQUEST, builder.build())
        }

        private fun action(
            context: Context,
            label: Int,
            action: String,
            requestCode: Int,
            text: String?,
        ): Notification.Action {
            val intent = Intent(context, RequestActionReceiver::class.java).setAction(action).putExtra(EXTRA_TEXT, text)
            val pending = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Action.Builder(null, context.getString(label), pending).build()
        }

        fun decide(context: Context, accept: Boolean) {
            MethodChannel(engine(context).dartExecutor.binaryMessenger, RECEIVER_CHANNEL)
                .invokeMethod("decide", mapOf("accept" to accept))
        }

        private fun notifyReceived(context: Context, title: String, text: String) {
            if (!ReceiverSettings.get(context, ReceiverSettings.NOTIFY_RECEIVED) || (activityAttached && MainActivity.resumed)) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            createChannels(context, manager)
            val intent = Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_HISTORY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val notification = Notification.Builder(context, NOTIFICATION_CHANNEL_RECEIVED)
                .setSmallIcon(R.drawable.ic_stat_receiver)
                .setContentTitle(sanitize(title, 80))
                .setContentText(sanitize(text, MAX_NOTIFICATION_TEXT))
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        5,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .setAutoCancel(true)
                .build()
            manager.notify(NOTIFICATION_ID_RECEIVED, notification)
        }

        fun copyToClipboard(context: Context, text: String) {
            val clipped = text.take(MAX_CLIPBOARD_TEXT)
            if (clipped.isEmpty()) {
                return
            }
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("LocalSend", clipped))
        }

        private fun applySetting(context: Context, key: String, value: Boolean) {
            when (key) {
                ReceiverSettings.BACKGROUND -> if (value) start(context) else stop(context)
                ReceiverSettings.KEEP_AWAKE -> applyKeepAwake(context)
            }
        }

        private fun isIgnoringBatteryOptimizations(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

        @android.annotation.SuppressLint("BatteryLife")
        private fun requestIgnoreBatteryOptimizations(context: Context) {
            val direct = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            )
            val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            try {
                context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w(TAG, "Could not ask for the battery exemption", e)
                context.startActivity(list.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        private var visibleWakeLock: PowerManager.WakeLock? = null
        private var multicastLock: WifiManager.MulticastLock? = null

        fun applyKeepAwake(context: Context) {
            if (running && ReceiverSettings.get(context, ReceiverSettings.KEEP_AWAKE)) {
                if (visibleWakeLock?.isHeld != true) {
                    visibleWakeLock = context.getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalSend:Visible")
                        .apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                }
                if (multicastLock?.isHeld != true) {
                    multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
                        .createMulticastLock("LocalSend:Visible")
                        .apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                }
            } else {
                visibleWakeLock?.let { if (it.isHeld) it.release() }
                visibleWakeLock = null
                multicastLock?.let { if (it.isHeld) it.release() }
                multicastLock = null
            }
        }

        fun cancelIncomingRequest(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID_REQUEST)
        }

        private var wakeLock: PowerManager.WakeLock? = null

        private fun onSessionPhase(context: Context, phase: String) {
            if (phase != PHASE_WAITING) {
                cancelIncomingRequest(context)
            }
            if (phase == PHASE_RECEIVING) {
                acquireWakeLock(context)
            } else {
                releaseWakeLock()
            }
        }

        private fun acquireWakeLock(context: Context) {
            if (wakeLock?.isHeld != true) {
                wakeLock = context.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalSend:Receiver")
                    .apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
            }
        }

        fun releaseWakeLock() {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }

        private fun openAppIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun createChannels(context: Context, manager: NotificationManager) {
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_SERVICE,
                    context.getString(R.string.receiver_channel_service),
                    NotificationManager.IMPORTANCE_MIN,
                ).apply { setShowBadge(false) },
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_REQUESTS,
                    context.getString(R.string.receiver_channel_requests),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_RECEIVED,
                    context.getString(R.string.receiver_channel_received),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }

        private fun sanitize(value: String, max: Int): String {
            val cleaned = value.replace(Regex("[\\u0000-\\u001F\\u007F]"), " ").trim()
            if (cleaned.isEmpty()) {
                return "LocalSend"
            }
            return if (cleaned.length <= max) cleaned else cleaned.substring(0, max)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_QUIT) {
            quit()
            return START_NOT_STICKY
        }

        val manager = getSystemService(NotificationManager::class.java)
        createChannels(this, manager)
        val quitIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ReceiverService::class.java).setAction(ACTION_QUIT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, NOTIFICATION_CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_receiver)
            .setContentTitle(getString(R.string.receiver_notification_title))
            .setContentText(getString(R.string.receiver_notification_text))
            .setContentIntent(openAppIntent(this))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.receiver_quit), quitIntent).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID_SERVICE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID_SERVICE, notification)
        }

        running = true
        applyKeepAwake(this)
        engine(this)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        applyKeepAwake(this)
        releaseWakeLock()
        super.onDestroy()
    }

    private fun quit() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        releaseWakeLock()
        cancelIncomingRequest(this)
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

class ReceiverStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED ->
                if (ReceiverSettings.get(context, ReceiverSettings.BOOT)) ReceiverService.start(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> ReceiverService.start(context)
        }
    }
}

class RequestActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReceiverService.cancelIncomingRequest(context)
        when (intent.action) {
            ACTION_ACCEPT -> {
                if (ReceiverSettings.get(context, ReceiverSettings.REQUEST_ACTIONS)) {
                    ReceiverService.decide(context, true)
                }
            }
            ACTION_DECLINE -> {
                if (ReceiverSettings.get(context, ReceiverSettings.REQUEST_ACTIONS)) {
                    ReceiverService.decide(context, false)
                }
            }
            ACTION_COPY -> {
                intent.getStringExtra(EXTRA_TEXT)?.let { ReceiverService.copyToClipboard(context, it) }
                ReceiverService.decide(context, true)
            }
        }
    }
}
