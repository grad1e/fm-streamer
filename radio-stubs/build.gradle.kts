// Compile-time stand-ins for Android's hidden broadcast-radio API (android.hardware.radio).
// compileOnly in :app, so none of this ships: at runtime the phone's real framework classes are used.
import java.util.Properties

plugins { `java-library` }

val sdkDir = Properties().apply {
  rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME")

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
  compileOnly(files("$sdkDir/platforms/android-37.0/android.jar"))
}
