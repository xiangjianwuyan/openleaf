package org.openleaf.reader

import android.app.Application
import com.facebook.react.ReactApplication
import com.facebook.react.ReactHost
import com.facebook.react.defaults.DefaultNewArchitectureEntryPoint
import com.facebook.react.defaults.DefaultReactHost.getDefaultReactHost
import com.facebook.react.shell.MainReactPackage
import com.facebook.react.soloader.OpenSourceMergedSoMapping
import com.facebook.soloader.SoLoader

/** RN brownfield host: production bundle shipped in assets, no dev server. */
class OpenLeafApplication : Application(), ReactApplication {
    override val reactHost: ReactHost by lazy {
        getDefaultReactHost(
            context = applicationContext,
            packageList = listOf(
                MainReactPackage(),
                OpenLeafNativePackage(),
            ),
            useDevSupport = false,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // We consume the AARs directly, without the Gradle plugin's generated entry point.
        SoLoader.init(this, OpenSourceMergedSoMapping)
        DefaultNewArchitectureEntryPoint.load()
    }
}
