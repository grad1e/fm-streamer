package com.grad1e.fmlistener.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grad1e.fmlistener.data.Screen
import com.grad1e.fmlistener.data.SetupStep
import androidx.core.content.ContextCompat
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.grad1e.fmlistener.ui.Hinge
import com.grad1e.fmlistener.ui.ListenerApp

class MainActivity : ComponentActivity() {
  private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

  override fun onCreate(savedInstanceState: Bundle?) {
    // The board is always dark, so the status and navigation bar icons are always light,
    // whatever the phone's own light/dark setting is.
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    super.onCreate(savedInstanceState)
    val model = (application as ListenerApplication).model
    setContent {
      val hinge by produceState<Hinge?>(null) {
        WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
          value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull {
            it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL
          }?.bounds?.let { Hinge(it.top.toFloat(), it.bottom.toFloat()) }
        }
      }
      // Back on the sign-in step returns to the address step instead of closing the app.
      val screen by model.screen.collectAsStateWithLifecycle()
      val setup by model.setup.collectAsStateWithLifecycle()
      BackHandler(enabled = screen == Screen.Setup && setup.step == SetupStep.SignIn) { model.back() }
      ListenerApp(model, hinge)
    }
    // The playing notification (with Stop, next and previous) needs this on Android 13 and later.
    if (Build.VERSION.SDK_INT >= 33 &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
      askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }
}
