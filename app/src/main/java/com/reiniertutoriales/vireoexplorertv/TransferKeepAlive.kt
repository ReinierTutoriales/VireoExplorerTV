package com.reiniertutoriales.vireoexplorertv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground while a user-started copy, move, delete or archive runs, so leaving the
 * app or the screen saver does not let the system reclaim it halfway. Short operations finish before the
 * service is requested. The service stops itself once no operation is active, so it is never stopped before
 * it has called startForeground.
 */
internal object TransferKeepAlive {
    private const val START_DELAY_MS = 1_500L
    private val active = MutableStateFlow(0)

    internal val activeOperations: StateFlow<Int> = active.asStateFlow()

    class Handle internal constructor(private val starter: Job) {
        private var stopped = false

        fun stop() {
            if (stopped) return
            stopped = true
            starter.cancel()
            active.update { (it - 1).coerceAtLeast(0) }
        }
    }

    fun start(context: Context, scope: CoroutineScope): Handle {
        val appContext = context.applicationContext
        active.update { it + 1 }
        val starter = scope.launch {
            delay(START_DELAY_MS)
            try {
                ContextCompat.startForegroundService(appContext, Intent(appContext, TransferService::class.java))
            } catch (_: IllegalStateException) {
                // Not allowed from the background (ForegroundServiceStartNotAllowedException): the operation
                // still runs for as long as the process does.
            } catch (_: SecurityException) {
            }
        }
        return Handle(starter)
    }
}

class TransferService : Service() {
    private val scope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = ContextCompat.getSystemService(this, NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager != null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.transfer_notification_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.symbol_content_copy)
            .setContentTitle(getString(R.string.transfer_notification_title))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
        scope.launch {
            TransferKeepAlive.activeOperations.first { it == 0 }
            finish()
        }
        return START_NOT_STICKY
    }

    // Android 15+ limits dataSync services; the system requires them to stop when the limit is reached.
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish()
    }

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "file_operations"
        const val NOTIFICATION_ID = 41
    }
}
