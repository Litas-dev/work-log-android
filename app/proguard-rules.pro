# Work Log uses no reflection-heavy libraries in release builds.
# Keep kotlinx.serialization metadata for backup and update models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.worklog.app.backup.** { *; }
-keepclassmembers class com.worklog.app.update.** { *; }
