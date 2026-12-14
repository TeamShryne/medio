# medio-core (gomobile) + NewPipe keep rules
-keep class ytmusic.** { *; }
-keep class go.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn com.google.android.youtube.api.**
-keepattributes Signature, InnerClasses, EnclosingMethod
