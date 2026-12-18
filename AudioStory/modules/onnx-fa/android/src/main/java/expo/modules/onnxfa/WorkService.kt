package expo.modules.onnxfa

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

// خدمة في المقدمة: إشعار ثابت فيه التقدم وزرار إيقاف — بتخلّي أندرويد مايقفلش التطبيق وهو بيشتغل في الخلفية
class WorkService : Service() {
  companion object {
    const val CHANNEL = "audiostory_work"
    const val NOTIF_ID = 4711
    const val ACTION_START = "expo.modules.onnxfa.START"
    const val ACTION_STOP = "expo.modules.onnxfa.STOP"
    @Volatile var running = false
    @Volatile var wantRun = false   // لو اتطلب إيقاف قبل ما الخدمة تلحق تبدأ ⇒ تبدأ وتقفل فوراً (من غير كراش أندرويد)
    @Volatile var onStopRequested: (() -> Unit)? = null
    @Volatile var title: String = "Audio Story"
    @Volatile var text: String = ""
    @Volatile var progress: Int = -1

    fun ensureChannel(ctx: Context) {
      if (Build.VERSION.SDK_INT >= 26) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
          val ch = NotificationChannel(CHANNEL, "المعالجة في الخلفية", NotificationManager.IMPORTANCE_LOW)
          ch.setShowBadge(false)
          nm.createNotificationChannel(ch)
        }
      }
    }

    // 5.4.0: إشعار تنبيه منفصل (مش الإشعار الثابت) — بيظهر كل ما عملية ترجع للمعالج العادي (CPU) أو تقف بسبب
    const val ALERT_CHANNEL = "audiostory_alert"
    private var alertSeq = 0
    fun alert(ctx: Context, title: String, text: String): Boolean {
      val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ALERT_CHANNEL) == null) {
        val ch = NotificationChannel(ALERT_CHANNEL, "تنبيهات المعالج", NotificationManager.IMPORTANCE_DEFAULT)
        ch.description = "تنبيه لما عملية ترجع للمعالج العادي (CPU) بدل المعالج اللي اخترته"
        nm.createNotificationChannel(ch)
      }
      @Suppress("DEPRECATION")
      val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, ALERT_CHANNEL) else Notification.Builder(ctx)
      val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
      if (launch != null) {
        launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        b.setContentIntent(PendingIntent.getActivity(ctx, 2, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
      }
      b.setSmallIcon(android.R.drawable.stat_sys_warning)
      b.setContentTitle(title)
      b.setContentText(text)
      b.setStyle(Notification.BigTextStyle().bigText(text))
      b.setAutoCancel(true)
      return try { nm.notify(4800 + (alertSeq++ % 50), b.build()); true } catch (e: Exception) { false }
    }

    private fun newBuilder(ctx: Context): Notification.Builder {
      return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL) else legacyBuilder(ctx)
    }

    @Suppress("DEPRECATION")
    private fun legacyBuilder(ctx: Context): Notification.Builder = Notification.Builder(ctx)

    fun build(ctx: Context): Notification {
      ensureChannel(ctx)
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      val b = newBuilder(ctx)
      val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
      if (launch != null) {
        launch.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        b.setContentIntent(PendingIntent.getActivity(ctx, 0, launch, flags))
      }
      val stopPi = PendingIntent.getService(ctx, 1, Intent(ctx, WorkService::class.java).setAction(ACTION_STOP), flags)
      b.setSmallIcon(android.R.drawable.stat_notify_sync)
      b.setContentTitle(title)
      b.setContentText(text)
      b.setOngoing(true)
      b.setOnlyAlertOnce(true)
      if (progress >= 0) b.setProgress(100, progress, false) else b.setProgress(0, 0, true)
      b.addAction(Notification.Action.Builder(Icon.createWithResource(ctx, android.R.drawable.ic_media_pause), "إيقاف", stopPi).build())
      return b.build()
    }
  }

  private var wakeLock: PowerManager.WakeLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      val cb = onStopRequested
      if (cb != null) cb() else stopNow()
      return START_NOT_STICKY
    }
    try {
      val n = build(this)
      if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
      else startForeground(NOTIF_ID, n)
    } catch (e: Exception) { stopNow(); return START_NOT_STICKY } // أندرويد رفض (مثلاً اتبدأت والتطبيق برّه) ⇒ الشغل يكمّل عادي من غير إشعار
    running = true
    if (!wantRun) { stopNow(); return START_NOT_STICKY }
    if (wakeLock == null) {
      val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
      val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AudioStory:work")
      wl.setReferenceCounted(false)
      wl.acquire(6L * 60L * 60L * 1000L)
      wakeLock = wl
    }
    return START_NOT_STICKY
  }

  private fun stopNow() {
    running = false
    wantRun = false
    try { stopForeground(Service.STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
    stopSelf()
  }

  // أندرويد 15: وقت الخدمات من النوع ده محدود ⇒ نقف بهدوء ونحفظ (الصفحة بتحفظ عند كل مرحلة)
  override fun onTimeout(startId: Int, fgsType: Int) {
    try { onStopRequested?.invoke() } catch (e: Exception) { }
    stopNow()
  }

  override fun onDestroy() {
    running = false
    try { wakeLock?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
    wakeLock = null
    super.onDestroy()
  }
}
