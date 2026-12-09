package org.allpick.interpreter

import android.app.Application
import android.os.Build
import com.google.android.gms.ads.MobileAds

class AllpickInterpreterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        InterpreterBillingManager.init(this)
        InterpreterAdManager.onAppLaunch(this)
        if (!Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) {
            try {
                MobileAds.initialize(this) {}
                InterpreterAdManager.preloadInterstitial(this)
            } catch (_: Throwable) {
            }
        }
    }
}
