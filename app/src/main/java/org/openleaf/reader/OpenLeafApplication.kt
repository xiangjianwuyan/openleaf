package org.openleaf.reader

import android.app.Application
import com.facebook.react.ReactApplication
import com.facebook.react.ReactNativeHost
import com.facebook.react.ReactPackage
import com.facebook.react.shell.MainReactPackage
import com.facebook.react.soloader.OpenSourceMergedSoMapping
import com.facebook.soloader.SoLoader
import java.io.IOException

/** RN brownfield host: production bundle shipped in assets, no dev server. */
class OpenLeafApplication : Application(), ReactApplication {
    override fun onCreate() {
        super.onCreate()
        // ReactActivityDelegate reads C++ feature flags before ReactInstanceManager exists,
        // so SoLoader must be initialized here (standard RN MainApplication behavior).
        // RN merges libreact_featureflagsjni.so (and friends) into libreactnative.so, so the
        // ExternalSoMapping must be installed or dlopen("libreact_featureflagsjni.so") fails.
        try {
            SoLoader.init(this, OpenSourceMergedSoMapping)
        } catch (e: IOException) {
            throw RuntimeException("Failed to initialize SoLoader", e)
        }
    }

    private val host = object : ReactNativeHost(this) {
        override fun getUseDeveloperSupport(): Boolean = false

        override fun getPackages(): List<ReactPackage> = listOf(
            MainReactPackage(),
            OpenLeafNativePackage(),
        )

        // getJSBundleFile may be overridden later for a downloaded bundle; default
        // ReactNativeHost.getBundleAssetName() already points at index.android.bundle.
    }

    override val reactNativeHost: ReactNativeHost get() = host
}
