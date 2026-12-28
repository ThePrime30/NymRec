# Privileged capture server: started by name through `app_process` (root / ADB)
# and by Shizuku as a UserService, so its entry points must survive R8.
-keep class com.nymrec.recorder.server.** { *; }
-keep class com.nymrec.recorder.engine.** { *; }
-keep class com.nymrec.recorder.IRecorderService** { *; }
-keep class rikka.shizuku.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.jetbrains.annotations.**
-dontwarn dalvik.system.VMRuntime
