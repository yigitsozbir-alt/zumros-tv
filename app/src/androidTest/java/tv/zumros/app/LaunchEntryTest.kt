package tv.zumros.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Which activity the system opens for the app. Debug builds also carry LeakCanary's
 * "Leaks" launcher alias, so these run against the same package a tester installs.
 */
@RunWith(AndroidJUnit4::class)
class LaunchEntryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val packageManager = context.packageManager

    /** The package's front door: what Settings → App info → Open starts on a phone. */
    @Test
    fun theFrontDoorIsMainActivity() {
        val intent = packageManager.getLaunchIntentForPackage(context.packageName)

        assertEquals(MAIN_ACTIVITY, intent?.component?.className)
    }

    /** The TV home screen's tile, and Open in the TV's settings. */
    @Test
    fun theTvLauncherOpensMainActivity() {
        val intent = packageManager.getLeanbackLaunchIntentForPackage(context.packageName)

        assertEquals(MAIN_ACTIVITY, intent?.component?.className)
    }

    /** Owner decision: the app never puts an icon of its own in a phone's app drawer, even where it installs on phones. */
    @Test
    fun mainActivityHasNoPhoneLauncherIcon() {
        val phoneLauncher = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(context.packageName)

        val entries = packageManager.queryIntentActivities(phoneLauncher, 0).map { it.activityInfo.name }

        assertFalse("phone launcher entries: $entries", MAIN_ACTIVITY in entries)
    }
}

private val MAIN_ACTIVITY = MainActivity::class.java.name
