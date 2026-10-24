package io.github.p2kkx.braviascreensaver

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/** Launcher entry: runs the same slideshow, to test the config without waiting for the screensaver. */
class MainActivity : Activity() {
    private lateinit var slideshow: Slideshow

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Creates /sdcard/Android/data/<package>/files so a config can be adb-pushed there.
        getExternalFilesDir(null)
        slideshow = Slideshow(this)
        setContentView(slideshow.view)
    }

    override fun onStart() {
        super.onStart()
        slideshow.start()
    }

    override fun onStop() {
        slideshow.stop()
        super.onStop()
    }
}
