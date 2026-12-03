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
