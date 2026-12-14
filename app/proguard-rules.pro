# medio-core (gomobile) + NewPipe keep rules
-keep class ytmusic.** { *; }
-keep class go.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn com.google.android.youtube.api.**
-keepattributes Signature, InnerClasses, EnclosingMethod
# Rhino (NewPipeExtractor JS engine) references desktop-only classes
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn org.mozilla.javascript.**
-dontwarn javax.xml.**
-dontwarn org.xml.sax.**
-dontwarn org.w3c.dom.**
-dontwarn sun.misc.**
