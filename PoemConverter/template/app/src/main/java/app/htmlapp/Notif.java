package app.htmlapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

/** 17.2: every switch from the GPU to the CPU is announced: a notification, a toast and a log line, all with the reason. */
final class Notif {
    private Notif() { }
    private static final String CH = "align_ep";

    static void cpuFallback(Context c, String reason) {
        String msg = "المحاذاة تعمل على المعالج المركزي (CPU) لأن كرت الشاشة لم يعمل: " + reason;
        Log.w("PoemAlign", "CPU fallback: " + reason);
        Context a = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            try { Toast.makeText(a, msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
        });
        post(a, 7301, "المحاذاة على المعالج المركزي", msg);
    }

    static void post(Context a, int id, String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CH, "تنبيهات المحاذاة", NotificationManager.IMPORTANCE_DEFAULT));
                b = new Notification.Builder(a, CH);
            } else b = new Notification.Builder(a);
            b.setSmallIcon(android.R.drawable.stat_sys_warning).setContentTitle(title).setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true);
            nm.notify(id, b.build());
        } catch (Throwable e) { Log.w("PoemAlign", "notify: " + e); }
    }
}
