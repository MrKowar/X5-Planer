package com.example.x5planer;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.util.Calendar;
import java.util.TimeZone;

// «Импульс»: каждый день в 20:00 (по Москве) — «Не забудь внести общее количество заказов по Импульсу»,
// если идёт период Импульса и сегодня цифры ещё не обновляли. Выключается общим переключателем напоминаний.
public class ImpulseReminderReceiver extends BroadcastReceiver {

    static final String PREFS = "ImpulsePrefs";
    private static final int REQUEST_CODE = 2400;
    private static final int NOTIFICATION_ID = 5200;

    @Override
    public void onReceive(Context context, Intent intent) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String today = MainActivity.getMoscowDateStr(0);
        String from = p.getString("from", ""), to = p.getString("to", "");
        boolean inPeriod = !from.isEmpty() && today.compareTo(from) >= 0 && today.compareTo(to) <= 0;
        boolean updatedToday = today.equals(p.getString("updated_date", ""));
        // Выходной по Импульсу — не напоминаем (список пуст — значит старая версия, напоминаем как раньше)
        String workDays = p.getString("work_days", "[]");
        boolean workDay = workDays.length() <= 2 || workDays.contains("\"" + today + "\"");
        if (inPeriod && workDay && !updatedToday && MainActivity.appRemindersEnabled(context) && canNotify(context)) {
            Intent open = new Intent(context, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, 61, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, MainActivity.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("X5 Planer · Импульс")
                    .setContentText("Не забудь внести общее количество заказов по Импульсу")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, b.build());
        }
        // Период ещё не закончился — завтра в 20:00 снова
        if (!to.isEmpty() && today.compareTo(to) < 0) schedule(context);
    }

    private static boolean canNotify(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    static void schedule(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Europe/Moscow"));
        c.set(Calendar.HOUR_OF_DAY, 20);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, REQUEST_CODE, new Intent(ctx, ImpulseReminderReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
        }
    }

    static void cancel(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(PendingIntent.getBroadcast(ctx, REQUEST_CODE, new Intent(ctx, ImpulseReminderReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }
}
