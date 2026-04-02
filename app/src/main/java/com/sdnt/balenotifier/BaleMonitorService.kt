package com.sdnt.balenotifier

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BaleMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var baselineReady = false
    private var lastSnapshot = BaleApi.UnreadSnapshot(0, emptyMap(), emptyMap())
    private var lastActiveCalls = emptyMap<String, BaleApi.CallLog>()
    private val peerMetaCache = linkedMapOf<String, BaleApi.PeerMeta>()
    private var currentToken: String? = null
    private var nextNotificationId = 2000

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring(removeNotification = true)
                return START_NOT_STICKY
            }

            else -> {
                startMonitoring()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun startMonitoring() {
        createNotificationChannels()
        startForeground(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification(getString(R.string.service_waiting_for_login)))
        BaleSessionStore.setMonitoringEnabled(this, true)

        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            while (isActive) {
                try {
                    val token = BaleSessionStore.getAccessToken(this@BaleMonitorService)
                    if (token.isNullOrBlank()) {
                        baselineReady = false
                        currentToken = null
                        BaleSessionStore.setLastEvent(this@BaleMonitorService, getString(R.string.service_waiting_for_login))
                        updateForeground(getString(R.string.service_waiting_for_login))
                        delay(POLL_MS)
                        continue
                    }

                    if (token != currentToken) {
                        currentToken = token
                        baselineReady = false
                        lastSnapshot = BaleApi.UnreadSnapshot(0, emptyMap(), emptyMap())
                        lastActiveCalls = emptyMap()
                        peerMetaCache.clear()
                    }

                    val api = BaleApi(token)
                    val snapshot = api.fetchUnreadSnapshot()
                    val activeCalls = api.fetchActiveCalls()

                    val peersToResolve = uniquePeers(snapshot, activeCalls)
                        .filter { !peerMetaCache.containsKey(BaleApi.peerKey(it)) }
                    if (peersToResolve.isNotEmpty()) {
                        peerMetaCache.putAll(api.resolvePeerMeta(peersToResolve))
                    }

                    if (!baselineReady) {
                        baselineReady = true
                        lastSnapshot = snapshot
                        lastActiveCalls = activeCalls
                        BaleSessionStore.setLastEvent(this@BaleMonitorService, getString(R.string.baseline_ready))
                        updateForeground(getString(R.string.service_monitoring_fmt, POLL_SECONDS))
                        delay(POLL_MS)
                        continue
                    }

                    val unreadEvents = diffUnread(lastSnapshot, snapshot)
                    val callChanges = diffActiveCalls(lastActiveCalls, activeCalls)
                    val newCallPeerKeys = callChanges.fresh
                        .mapNotNull { it.peer?.let(BaleApi::peerKey) }
                        .toSet()

                    formatUnreadNotification(unreadEvents, newCallPeerKeys)?.let { text ->
                        postEventNotification(text)
                        BaleSessionStore.setLastEvent(this@BaleMonitorService, text)
                    }

                    formatCallNotification(callChanges.fresh)?.let { text ->
                        postEventNotification(text)
                        BaleSessionStore.setLastEvent(this@BaleMonitorService, text)
                    }

                    formatMissedCallNotification(callChanges.missed)?.let { text ->
                        postEventNotification(text)
                        BaleSessionStore.setLastEvent(this@BaleMonitorService, text)
                    }

                    lastSnapshot = snapshot
                    lastActiveCalls = activeCalls
                    updateForeground(getString(R.string.service_monitoring_fmt, POLL_SECONDS))
                } catch (t: Throwable) {
                    val message = t.message ?: t.javaClass.simpleName
                    BaleSessionStore.setLastEvent(this@BaleMonitorService, getString(R.string.service_error_fmt, message))
                    updateForeground(getString(R.string.service_error_fmt, message))
                }

                delay(POLL_MS)
            }
        }
    }

    private fun stopMonitoring(removeNotification: Boolean) {
        BaleSessionStore.setMonitoringEnabled(this, false)
        monitorJob?.cancel()
        monitorJob = null
        if (removeNotification) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.notification_channel_service_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_service_desc)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_EVENTS,
                getString(R.string.notification_channel_events_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.notification_channel_events_desc)
            }
        )
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            buildStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.foreground_title))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, getString(R.string.stop_action), stopIntent)
            .build()
    }

    private fun updateForeground(contentText: String) {
        NotificationManagerCompat.from(this)
            .notify(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification(contentText))
    }

    private fun postEventNotification(text: String) {
        if (!canPostNotifications(this)) return
        val openIntent = PendingIntent.getActivity(
            this,
            nextNotificationId,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_EVENTS)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(this).notify(nextNotificationId++, notification)
    }

    private fun uniquePeers(
        snapshot: BaleApi.UnreadSnapshot,
        activeCalls: Map<String, BaleApi.CallLog>
    ): List<BaleApi.Peer> {
        val byKey = linkedMapOf<String, BaleApi.Peer>()
        snapshot.peers.values.forEach { byKey[BaleApi.peerKey(it)] = it }
        activeCalls.values.mapNotNull { it.peer }.forEach { byKey[BaleApi.peerKey(it)] = it }
        return byKey.values.toList()
    }

    private data class UnreadEvent(
        val key: String,
        val peer: BaleApi.Peer,
        val delta: Int,
        val totalUnread: Int
    )

    private data class CallChanges(
        val fresh: List<BaleApi.CallLog>,
        val missed: List<BaleApi.CallLog>
    )

    private fun diffUnread(
        prev: BaleApi.UnreadSnapshot,
        curr: BaleApi.UnreadSnapshot
    ): List<UnreadEvent> {
        val out = mutableListOf<UnreadEvent>()
        for ((key, count) in curr.dialogs) {
            val oldCount = prev.dialogs[key] ?: 0
            if (count > oldCount) {
                val peer = curr.peers[key] ?: prev.peers[key] ?: continue
                out += UnreadEvent(
                    key = key,
                    peer = peer,
                    delta = count - oldCount,
                    totalUnread = count
                )
            }
        }
        return out
    }

    private fun diffActiveCalls(
        prev: Map<String, BaleApi.CallLog>,
        curr: Map<String, BaleApi.CallLog>
    ): CallChanges {
        val fresh = mutableListOf<BaleApi.CallLog>()
        val missed = mutableListOf<BaleApi.CallLog>()

        for ((id, call) in curr) {
            if (!prev.containsKey(id)) fresh += call
        }
        for ((id, call) in prev) {
            if (curr.containsKey(id)) continue
            if (call.duration == 0) missed += call
        }
        return CallChanges(fresh = fresh, missed = missed)
    }

    private fun formatUnreadNotification(
        events: List<UnreadEvent>,
        newCallPeerKeys: Set<String>
    ): String? {
        val filtered = events.filter { !newCallPeerKeys.contains(BaleApi.peerKey(it.peer)) }
        if (filtered.isEmpty()) return null
        val lines = mutableListOf("Bale notifications")
        for (event in filtered) {
            val meta = peerMetaCache[event.key]
            val label = friendlyPeerLabel(event.peer, meta)
            val noun = when (meta?.kind) {
                "channel" -> "channel"
                "group" -> "group"
                else -> "chat"
            }
            if (event.peer.type == 1) {
                val suffix = if (event.delta > 1) " (${event.delta})" else ""
                lines += "- New message from $label$suffix"
            } else {
                val plural = if (event.delta > 1) "s" else ""
                lines += "- ${event.delta} new message$plural in $noun $label"
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatCallNotification(calls: List<BaleApi.CallLog>): String? {
        if (calls.isEmpty()) return null
        val lines = mutableListOf("Bale notifications")
        for (call in calls) {
            val label = friendlyPeerLabel(call.peer, call.peer?.let { peerMetaCache[BaleApi.peerKey(it)] })
            if (call.peer?.type == 1) {
                lines += "- Incoming Bale ${if (call.video) "video " else ""}call from $label"
            } else {
                lines += "- Incoming Bale ${if (call.video) "video " else ""}call in $label"
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatMissedCallNotification(calls: List<BaleApi.CallLog>): String? {
        if (calls.isEmpty()) return null
        val lines = mutableListOf("Bale notifications")
        for (call in calls) {
            val label = friendlyPeerLabel(call.peer, call.peer?.let { peerMetaCache[BaleApi.peerKey(it)] })
            if (call.peer?.type == 1) {
                lines += "- Missed Bale ${if (call.video) "video " else ""}call from $label"
            } else {
                lines += "- Missed Bale ${if (call.video) "video " else ""}call in $label"
            }
        }
        return lines.joinToString("\n")
    }

    private fun friendlyPeerLabel(peer: BaleApi.Peer?, meta: BaleApi.PeerMeta?): String {
        if (meta?.label != null) return meta.label
        if (peer == null) return "unknown chat"
        return if (peer.type == 1) "user ${peer.id}" else "chat ${peer.id}"
    }

    companion object {
        const val ACTION_START = "com.sdnt.balenotifier.action.START"
        const val ACTION_STOP = "com.sdnt.balenotifier.action.STOP"
        private const val CHANNEL_SERVICE = "bale_monitor_service"
        private const val CHANNEL_EVENTS = "bale_monitor_events"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val POLL_MS = 10_000L
        private const val POLL_SECONDS = 10

        fun buildStartIntent(context: Context): Intent {
            return Intent(context, BaleMonitorService::class.java).setAction(ACTION_START)
        }

        fun buildStopIntent(context: Context): Intent {
            return Intent(context, BaleMonitorService::class.java).setAction(ACTION_STOP)
        }

        private fun canPostNotifications(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        }
    }
}
