package com.firepay.app

import android.app.Application
import com.firepay.app.data.Config
import com.firepay.app.data.Connectivity
import com.firepay.app.data.Store
import java.io.File

class FirePayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // App Check first, so every Firebase AI Logic call carries an attestation token.
        installAppCheck()
        store = Store(File(filesDir, "firepay.json"))
        Connectivity.start(this)
        Config.start()
    }

    companion object {
        lateinit var store: Store
            private set
    }
}
