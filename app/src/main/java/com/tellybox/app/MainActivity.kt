package com.tellybox.app

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.tellybox.app.ui.AppRoot
import com.tellybox.app.ui.AppTheme
import com.tellybox.app.ui.PipController

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppTheme { AppRoot() } }
    }

    /** Pressing Home while watching live TV shrinks it into a picture-in-picture window. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (PipController.liveActive && App.repo.prefs.pipEnabled) PipController.enter(this)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipController.inPip = isInPictureInPictureMode
    }
}
