package tv.zumros.app

import android.app.Application
import android.os.StrictMode
import kotlinx.coroutines.launch
import tv.zumros.app.diagnostics.DeviceReport

class ZumrosApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) enableStrictMode()
        container = AppContainer(this)
        if (BuildConfig.DEBUG) {
            container.applicationScope.launch { DeviceReport.log(this@ZumrosApplication, container.playbackTuning) }
        }
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
    }
}
