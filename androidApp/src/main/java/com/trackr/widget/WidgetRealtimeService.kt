package com.trackr.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.trackr.MainActivity
import com.trackr.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌面小组件实时刷新前台服务：
 * 有小组件实例时每分钟刷一次到站数据（[BusStopWidgetWorker.refreshNow]），
 * 没有实例时自动停止。通知栏常驻一条「实时候车卡更新中」。
 */
class WidgetRealtimeService : android.app.Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), FOREGROUND_TYPE)
        ensureLoop()
        return START_STICKY
    }

    private fun ensureLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (true) {
                val context = applicationContext
                val ids = BusStopWidget.glanceIds(context)
                if (ids.isEmpty()) {
                    stopSelf()
                    return@launch
                }
                runCatching { BusStopWidgetWorker.refreshNow(context) }
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "实时候车卡", NotificationManager.IMPORTANCE_LOW)
        )
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_trackr)
            .setContentTitle("实时候车卡更新中")
            .setContentText("桌面小组件每分钟自动刷新到站信息")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "widget_realtime"
        private const val NOTIFICATION_ID = 20001
        private const val REFRESH_INTERVAL_MS = 60_000L
        private const val FOREGROUND_TYPE = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

        fun start(context: Context) {
            if (BusStopWidget.glanceIds(context).isEmpty()) return
            ContextCompat.startForegroundService(context, Intent(context, WidgetRealtimeService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WidgetRealtimeService::class.java))
        }
    }
}
