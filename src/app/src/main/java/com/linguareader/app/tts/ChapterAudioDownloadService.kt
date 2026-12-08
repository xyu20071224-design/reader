package com.linguareader.app.tts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.linguareader.app.MainActivity
import com.linguareader.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** User-initiated chapter downloads run independently of the listening media session. */
class ChapterAudioDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null
    private var owner: OfflineChapterAudio? = null
    private var latestStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "offline_chapter_downloads"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channel, getString(R.string.offline_chapter_notification), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.offline_chapter_notification)).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(0, 0, true).build()
        ServiceCompat.startForeground(this, 7834, notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        val selected = OfflineChapterAudio.get(this)
        if (intent?.getStringExtra(OWNER) != selected.owner.path) {
            if (owner !== selected || work?.isActive != true) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (owner !== selected || work?.isActive != true) {
            work?.cancel()
            owner = selected
            work = scope.launch {
                try { selected.drain() } finally { if (owner === selected) stopSelfResult(latestStart) }
            }
        }
        return START_REDELIVER_INTENT
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object { internal const val OWNER = "library" }
}
