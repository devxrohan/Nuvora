package com.devxrohan.nuvora

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SplashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.nuvora_activity_splash)
        val wordmark = findViewById<View>(R.id.splash_wordmark_row)
        val spinner = findViewById<View>(R.id.splash_spinner)
        val duration = 220L
        wordmark.doOnLayout {
            spinner.animate().alpha(1f).setDuration(duration).start()
            lifecycleScope.launch {
                delay(duration)
                if (!isFinishing) {
                    val transition = ActivityOptions.makeCustomAnimation(
                        this@SplashActivity, android.R.anim.fade_in, android.R.anim.fade_out,
                    )
                    startActivity(Intent(this@SplashActivity, MainActivity::class.java), transition.toBundle())
                    finish()
                }
            }
        }
    }
}
