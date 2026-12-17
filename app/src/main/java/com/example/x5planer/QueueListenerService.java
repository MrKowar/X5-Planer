package com.example.x5planer;

import android.Manifest;
import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.app.PendingIntent;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ServerValue;
import com.google.firebase.database.ValueEventListener;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

// Живая очередь полигона.
// 1) Слушает уведомления только приложения курьерского приложения (com.x5.courierapp) и реагирует только на фразу
//    «На вас назначен новый заказ» — тогда курьер уходит в конец очереди своего полигона.
// 2) Пока курьер в очереди, держит в памяти очередь полигона: стал вторым — «Вы следующий!».
// 3) Кэширует последнюю очередь: пропала связь — в шторке «Вы после <имя>».
// Очередь живёт с 09:00 до 21:00 по Москве, на каждый день — своя ветка в базе.
public class QueueListenerService extends NotificationListenerService {

    static final String PREFS = "QueuePrefs";
    static final String X5_PACKAGE = "com.x5.courierapp";
    static final String ORDER_PHRASE = "На вас назначен новый заказ";
    static final int QUEUE_OPEN_MIN = 9 * 60, QUEUE_CLOSE_MIN = 21 * 60;
    private static final String CHANNEL_ID = MainActivity.CHANNEL_ID;
    private static final int NEXT_NOTIFICATION_ID = 5101;
    private static final int OFFLINE_NOTIFICATION_ID = 5102;

    static volatile QueueListenerService instance;

    private DatabaseReference queueRef, connRef;
    private ValueEventListener queueListener, connListener;
    private String listeningPath = null;
    private int lastPosition = -1;
    private long lastOrderTs = 0;
    private long myLastOrderAt = 0;   // когда в базе последний раз отмечен мой заказ (в т.ч. кнопкой «Выпал заказ»)
    private long serverOffset = 0;

    @Override
    public void onListenerConnected() {
        instance = this;
        ensureListening();
    }

    @Override
    public void onListenerDisconnected() {
        detach();
        instance = null;
    }

    @Override
    public void onDestroy() {
        detach();
        instance = null;
        super.onDestroy();
    }

    // ---------- Новый заказ из курьерского приложения ----------
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        // Тестовый режим для проверки с компьютера: флаг ставится только через adb (run-as), у курьеров его нет
        boolean shellTest = "com.android.shell".equals(sbn.getPackageName())
                && getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("shell_test", false);
        if (!shellTest && !X5_PACKAGE.equals(sbn.getPackageName())) return;
        Bundle ex = sbn.getNotification().extras;
        if (ex == null) return;
        String all = String.valueOf(ex.getCharSequence(Notification.EXTRA_TITLE)) + " "
                + String.valueOf(ex.getCharSequence(Notification.EXTRA_TEXT)) + " "
                + String.valueOf(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
        // Только точная фраза; «заказ собран», «поездка изменилась», «импульс» и прочее — мимо
        if (!all.contains(ORDER_PHRASE)) return;
        long now = System.currentTimeMillis();
        // Одно и то же уведомление система может прислать несколько раз (обновления) — считаем один заказ
        if (now - lastOrderTs < 45000) return;
        // Курьер уже нажал «Выпал заказ» в приложении — второй раз этот же заказ не считаем
        if (myLastOrderAt > 0 && (now + serverOffset) - myLastOrderAt < 45000) return;
        if (!isQueueActive(this) || !isQueueOpen(now)) return;
        lastOrderTs = now;
        onNewOrder();
    }

    private void onNewOrder() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String path = p.getString("queue_path", ""), me = p.getString("user_key", "");
        if (path.isEmpty() || me.isEmpty()) return;
        Map<String, Object> upd = new HashMap<>();
        upd.put(me + "/queueTs", ServerValue.TIMESTAMP);
        upd.put(me + "/lastOrderAt", ServerValue.TIMESTAMP);
        upd.put(me + "/orders", ServerValue.increment(1));
        upd.put("_meta/started", true);
        // Без сети Firebase сам дошлёт запись, когда связь появится
        SecurityGuard.ensureSignedIn();
        FirebaseDatabase.getInstance().getReference(path).updateChildren(upd);
        // В кэше переносим себя в конец — для подсказки «Вы после …» без сети
        try {
            JSONArray order = new JSONArray(p.getString("cached_order", "[]"));
            JSONArray names = new JSONArray(p.getString("cached_names", "[]"));
            JSONArray o2 = new JSONArray(), n2 = new JSONArray();
            String myName = p.getString("user_name", me);
            for (int i = 0; i < order.length(); i++) {
                if (!me.equals(order.optString(i))) { o2.put(order.optString(i)); n2.put(names.optString(i)); }
            }
            o2.put(me); n2.put(myName);
            p.edit().putString("cached_order", o2.toString()).putString("cached_names", n2.toString()).apply();
        } catch (Exception ignored) {}
        if (!isOnline()) showOfflineHint();
    }

    // ---------- Очередь полигона ----------
    static boolean isQueueActive(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
        return p.getBoolean("active", false) && MainActivity.getMoscowDateStr(0).equals(p.getString("day", ""));
    }

    static boolean isQueueOpen(long ts) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Europe/Moscow"));
        c.setTimeInMillis(ts);
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        return m >= QUEUE_OPEN_MIN && m < QUEUE_CLOSE_MIN;
    }

    private boolean onlineState = true;
    private boolean isOnline() { return onlineState; }

    // Вызывается при подключении и из приложения, когда курьер встал в очередь / вышел из неё
    synchronized void ensureListening() {
        boolean active = isQueueActive(this) && isQueueOpen(System.currentTimeMillis());
        String path = getSharedPreferences(PREFS, MODE_PRIVATE).getString("queue_path", "");
        if (!active || path.isEmpty()) { detach(); return; }
        if (path.equals(listeningPath)) return;
        detach();
        listeningPath = path;
        lastPosition = -1;
        SecurityGuard.ensureSignedIn();
        FirebaseDatabase.getInstance().getReference(".info/serverTimeOffset").addListenerForSingleValueEvent(new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) { Long o = s.getValue(Long.class); serverOffset = o == null ? 0 : o; }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        });
        queueRef = FirebaseDatabase.getInstance().getReference(path);
        queueListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snap) { onQueue(snap); }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        queueRef.addValueEventListener(queueListener);
        connRef = FirebaseDatabase.getInstance().getReference(".info/connected");
        connListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snap) {
                Boolean c = snap.getValue(Boolean.class);
                onlineState = c != null && c;
                if (onlineState) NotificationManagerCompat.from(QueueListenerService.this).cancel(OFFLINE_NOTIFICATION_ID);
                else showOfflineHint();
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {}
        };
        connRef.addValueEventListener(connListener);
    }

    private synchronized void detach() {
        if (queueRef != null && queueListener != null) queueRef.removeEventListener(queueListener);
        if (connRef != null && connListener != null) connRef.removeEventListener(connListener);
        queueRef = null; connRef = null; queueListener = null; connListener = null; listeningPath = null;
        NotificationManagerCompat nm = NotificationManagerCompat.from(this);
        nm.cancel(OFFLINE_NOTIFICATION_ID);
    }

    private static final class Entry {
        String key, name; long ts;
        Entry(String k, String n, long t) { key = k; name = n; ts = t; }
    }

    private void onQueue(DataSnapshot snap) {
        if (!isQueueActive(this) || !isQueueOpen(System.currentTimeMillis())) { detach(); return; }
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String me = p.getString("user_key", "");
        List<Entry> list = new ArrayList<>();
        for (DataSnapshot c : snap.getChildren()) {
            if (c.getKey() == null || c.getKey().startsWith("_")) continue;
            String status = c.child("status").getValue(String.class);
            if (!"active".equals(status)) continue;
            Long ts = c.child("queueTs").getValue(Long.class);
            String name = c.child("name").getValue(String.class);
            list.add(new Entry(c.getKey(), name == null ? c.getKey().replace('_', ' ') : name, ts == null ? Long.MAX_VALUE : ts));
            if (c.getKey().equals(me)) { Long lo = c.child("lastOrderAt").getValue(Long.class); myLastOrderAt = lo == null ? 0 : lo; }
        }
        list.sort((a, b) -> Long.compare(a.ts, b.ts));
        JSONArray order = new JSONArray(), names = new JSONArray();
        int pos = -1;
        for (int i = 0; i < list.size(); i++) {
            order.put(list.get(i).key); names.put(list.get(i).name);
            if (list.get(i).key.equals(me)) pos = i + 1;
        }
        p.edit().putString("cached_order", order.toString()).putString("cached_names", names.toString()).apply();
        // Стал вторым — тот, кто был перед вами, только что получил заказ
        if (pos == 2 && lastPosition > 2) notifyNext();
        lastPosition = pos;
    }

    private boolean canNotify() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private PendingIntent openApp() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 51, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void notifyNext() {
        if (!canNotify()) return;
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Вы следующий!")
                .setContentText("Ваша очередь следующая")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openApp())
                .setAutoCancel(true);
        NotificationManagerCompat.from(this).notify(NEXT_NOTIFICATION_ID, b.build());
    }

    // Нет связи: по последней сохранённой очереди подсказываем, за кем вы
    private void showOfflineHint() {
        if (!canNotify() || !isQueueActive(this)) return;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String me = p.getString("user_key", "");
        try {
            JSONArray order = new JSONArray(p.getString("cached_order", "[]"));
            JSONArray names = new JSONArray(p.getString("cached_names", "[]"));
            int idx = -1;
            for (int i = 0; i < order.length(); i++) if (me.equals(order.optString(i))) idx = i;
            if (idx < 0) return;
            String text = idx == 0 ? "Вы первый в очереди" : "Вы после " + names.optString(idx - 1);
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Нет связи — очередь по последним данным")
                    .setContentText(text)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openApp());
            NotificationManagerCompat.from(this).notify(OFFLINE_NOTIFICATION_ID, b.build());
        } catch (Exception ignored) {}
    }
}
