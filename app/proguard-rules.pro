# Shizuku starts the radio engine in the shell process by class name
# (EngineConnection passes FmEngine::class.java.name), so keep its name and constructors.
-keep class com.example.fmstreamer.radio.FmEngine { <init>(...); *; }

# Hidden radio APIs: compiled against :radio-stubs (compileOnly); the real classes are in the
# phone's framework, so R8 never sees them.
-dontwarn android.hardware.radio.**
