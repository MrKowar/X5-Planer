package com.example.x5planer;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.FirebaseDatabase;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

// Обмен сменами: раз в 15 минут смотрит новые объявления в shift_market и присылает уведомление,
// если на отмеченных полигонах отдают смену, или кто-то готов выйти в день, когда у человека смена.
// Работает и при закрытом приложении (WorkManager).
public class ShiftMarketWorker extends Worker {
    static final String PREFS = "MarketPrefs";
    private static final String WORK = "shift_market_check";
    private static final int NOTIFY_BASE = 5300;

    public ShiftMarketWorker(@NonNull Context ctx, @NonNull WorkerParameters p) { super(ctx, p); }

    static void configure(Context ctx, String polysJson, String ownPoly, String userKey, boolean notify, String myDatesJson) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit()
                .putString("polys", polysJson == null ? "[]" : polysJson)
                .putString("own_poly", ownPoly == null ? "" : ownPoly)
                .putString("user_key", userKey == null ? "" : userKey)
                .putString("my_dates", myDatesJson == null ? "[]" : myDatesJson)
                .putBoolean("notify", notify);
        // Первый запуск — старые объявления не присылаем
        if (p.getLong("last_seen", 0) == 0) e.putLong("last_seen", System.currentTimeMillis());
        if (p.getLong("chat_seen", 0) == 0) e.putLong("chat_seen", System.currentTimeMillis());
        e.apply();
        // Проверка идёт всегда: сообщения чата приходят даже при выключенных уведомлениях об объявлениях
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(ShiftMarketWorker.class, 15, TimeUnit.MINUTES).build());
    }

    private static Set<String> set(String json) {
        Set<String> out = new HashSet<>();
        try { JSONArray a = new JSONArray(json); for (int i = 0; i < a.length(); i++) out.add(a.optString(i)); } catch (Exception ignored) {}
        return out;
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String me = p.getString("user_key", "");
        if (me.isEmpty()) return Result.success();
        checkChats(ctx, p, me); // сообщения в чате обмена — приходят всегда
        if (!p.getBoolean("notify", false)) return Result.success();
        Set<String> polys = set(p.getString("polys", "[]"));
        Set<String> myDates = set(p.getString("my_dates", "[]"));
        String ownPoly = p.getString("own_poly", "");
        long lastSeen = p.getLong("last_seen", System.currentTimeMillis());
        try {
            SecurityGuard.ensureSignedInBlocking();
            DataSnapshot snap = Tasks.await(FirebaseDatabase.getInstance().getReference("shift_market")
                    .orderByChild("createdAt").startAt(lastSeen + 1).limitToLast(30).get(), 30, TimeUnit.SECONDS);
            long newest = lastSeen;
            String today = MainActivity.getMoscowDateStr(0);
            int n = 0;
            for (DataSnapshot c : snap.getChildren()) {
                Long created = c.child("createdAt").getValue(Long.class);
                if (created != null && created > newest) newest = created;
                if (!"open".equals(c.child("status").getValue(String.class))) continue;
                if (me.equals(c.child("userKey").getValue(String.class))) continue;
                String date = c.child("date").getValue(String.class);
                if (date == null || date.compareTo(today) < 0) continue;
                String type = c.child("type").getValue(String.class);
                String name = c.child("name").getValue(String.class);
                String title = null, text = null;
                if ("give".equals(type)) {
                    String poly = c.child("poly").getValue(String.class);
                    if (poly != null && polys.contains(poly)) {
                        title = "Отдают смену · " + prettyDate(date);
                        text = poly + (name != null ? " · " + name : "") + ". Нажмите, чтобы взять.";
                    }
                } else if ("want".equals(type)) {
                    boolean onMyPoly = false;
                    for (DataSnapshot pp : c.child("polys").getChildren()) if (ownPoly.equals(pp.getValue(String.class))) onMyPoly = true;
                    if (onMyPoly && myDates.contains(date)) {
                        title = "Могут взять вашу смену · " + prettyDate(date);
                        text = (name != null ? name : "Курьер") + " готов выйти. Можно отдать ему смену.";
                    }
                }
                if (title != null) notify(ctx, NOTIFY_BASE + (n++ % 20), title, text);
            }
            p.edit().putLong("last_seen", newest).apply();
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }

    // Новые сообщения: chat_index/<я>/<тема> = { at, from, name, text }
    private void checkChats(Context ctx, SharedPreferences p, String me) {
        try {
            SecurityGuard.ensureSignedInBlocking();
            long seen = p.getLong("chat_seen", System.currentTimeMillis());
            DataSnapshot snap = Tasks.await(FirebaseDatabase.getInstance().getReference("chat_index").child(me)
                    .orderByChild("at").startAt(seen + 1).get(), 30, TimeUnit.SECONDS);
            long newest = seen;
            int n = 0;
            for (DataSnapshot c : snap.getChildren()) {
                Long at = c.child("at").getValue(Long.class);
                if (at != null && at > newest) newest = at;
                if (me.equals(c.child("from").getValue(String.class))) continue;
                String name = c.child("name").getValue(String.class);
                String text = c.child("text").getValue(String.class);
                notify(ctx, NOTIFY_BASE + 40 + (n++ % 10), "💬 " + (name != null ? name : "Сообщение"), text != null ? text : "Новое сообщение об обмене сменой");
            }
            p.edit().putLong("chat_seen", newest).apply();
        } catch (Exception ignored) {}
    }

    private static String prettyDate(String d) {
        try {
            String[] m = {"января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря"};
            return Integer.parseInt(d.substring(8, 10)) + " " + m[Integer.parseInt(d.substring(5, 7)) - 1];
        } catch (Exception e) { return d; }
    }

    private static void notify(Context ctx, int id, String title, String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra("open_tab", "market");
        PendingIntent pi = PendingIntent.getActivity(ctx, 71, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, MainActivity.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setAutoCancel(true);
        NotificationManagerCompat.from(ctx).notify(id, b.build());
    }
}
