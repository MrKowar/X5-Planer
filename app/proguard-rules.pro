# Мост JS ↔ Java: методы с @JavascriptInterface вызываются из index.html по имени — их нельзя переименовывать
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keep class com.example.x5planer.MainActivity$WebAppInterface { *; }
# Firebase приносит свои правила; WorkManager — тоже
-keepattributes Signature, *Annotation*
# WorkManager хранит задачи в базе Room — её классы создаются по имени, R8 не должен их трогать
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class androidx.work.impl.** { *; }
-keep class androidx.room.** { *; }
-dontwarn androidx.room.paging.**
# WorkManager создаёт свои классы (InputMerger, Worker'ы) по имени через рефлексию — без этого
# фоновая досылка сбоев (SyncWorker) молча не запускалась в v23–v24
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.ListenableWorker { public <init>(android.content.Context, androidx.work.WorkerParameters); }
-keep class * extends androidx.work.InputMerger { public <init>(); }
-keep class com.example.x5planer.** { *; }
