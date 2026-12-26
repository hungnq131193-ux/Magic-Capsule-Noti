# Components instantiated by the system via the manifest.
-keep class * extends android.app.Service
-keep class * extends android.content.BroadcastReceiver
-keep class * extends android.service.notification.NotificationListenerService
-keep class * extends android.service.quicksettings.TileService

# HONOR AI FreeGrip kit: it calls framework classes that exist only on HONOR phones, and is called back by them.
-keep class com.hihonor.smartgripkit.** { *; }
-dontwarn com.hihonor.android.hwextdevice.**
