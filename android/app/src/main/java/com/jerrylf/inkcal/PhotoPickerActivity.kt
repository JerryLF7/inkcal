package com.jerrylf.inkcal

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.jerrylf.inkcal.theme.InkcalTheme
import com.jerrylf.inkcal.ui.app.installImageLoader
import com.jerrylf.inkcal.ui.picker.PhotoPickerScreen

/**
 * 独立选择照片 / 本地上传模态 Activity。
 *
 * 按 M3 全屏模态页（Full-screen dialog，`✕` 关闭）语义，配自下而上滑入 / 向下滑出动画；
 * 取代旧版 Compose `Dialog`（关闭瞬间消失无动画、且复用 MainActivity ViewModelStore 的问题）。
 */
class PhotoPickerActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.modal_enter, R.anim.modal_stay)
      overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.modal_stay, R.anim.modal_exit)
    }

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    installImageLoader(this)

    setContent {
      InkcalTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          PhotoPickerScreen(onDismiss = { finish() })
        }
      }
    }
  }

  override fun finish() {
    super.finish()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      @Suppress("DEPRECATION")
      overridePendingTransition(R.anim.modal_stay, R.anim.modal_exit)
    }
  }

  companion object {
    fun start(context: Context) {
      val intent = Intent(context, PhotoPickerActivity::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        context.startActivity(intent)
      } else {
        val options =
          ActivityOptions.makeCustomAnimation(context, R.anim.modal_enter, R.anim.modal_stay)
        context.startActivity(intent, options.toBundle())
      }
    }
  }
}
