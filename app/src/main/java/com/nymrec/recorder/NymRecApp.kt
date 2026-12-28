package com.nymrec.recorder

import android.app.Application
import com.nymrec.recorder.service.RecordingService

class NymRecApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RecordingService.channels(this)
    }
}
