# Keep Interpreter, ML Kit, AdMob & Billing classes intact
-keep class org.allpick.interpreter.** { *; }
-keepattributes *Annotation*
-dontwarn com.android.billingclient.**
-dontwarn com.google.mlkit.**
