package tv.zumros.app

import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Which activity opens the app, and from where: a phone's app drawer, the TV home screen, and
 * Open in the system's settings. Debug builds carry LeakCanary, which brings a launcher entry
 * of its own unless it is turned off, so these run against the same package a tester installs.
 */
@RunWith(AndroidJUnit4::class)
class LaunchEntryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val packageManager = context.packageManager

    /** A phone's app drawer and home screen: one icon, the app's own (owner, 2026-12-11). */
    @Test
    fun aPhonesLauncherShowsOneIconAndItOpensMainActivity() {
        assertEquals(listOf(MAIN_ACTIVITY), entries(Intent.CATEGORY_LAUNCHER))
    }

    /** The TV home screen: one tile, the app's own. */
    @Test
    fun theTvLauncherShowsOneTileAndItOpensMainActivity() {
        assertEquals(listOf(MAIN_ACTIVITY), entries(Intent.CATEGORY_LEANBACK_LAUNCHER))
    }

    /** What Open in the system's settings starts, and what another app gets when it asks for this one. */
    @Test
    fun theFrontDoorIsMainActivityOnAPhoneAndOnATv() {
        val phone = packageManager.getLaunchIntentForPackage(context.packageName)
        val tv = packageManager.getLeanbackLaunchIntentForPackage(context.packageName)

        assertEquals(MAIN_ACTIVITY, phone?.component?.className)
        assertEquals(MAIN_ACTIVITY, tv?.component?.className)
    }

    @Test
    fun theEntryCarriesTheAppsOwnNameIconAndBanner() {
        val entry = packageManager.getActivityInfo(ComponentName(context, MAIN_ACTIVITY), 0)

        assertEquals("ZUMROS TV", entry.loadLabel(packageManager).toString())
        assertEquals(R.mipmap.ic_launcher, entry.iconResource)
        assertEquals(R.drawable.banner, entry.bannerResource)
    }

    /** A phone masks the icon to its own shape, and tints the symbol where the owner chose themed icons. */
    @Test
    fun theIconIsAdaptiveAndHasALayerForThemedIcons() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable

        assertNotNull(icon.background)
        assertNotNull(icon.foreground)
        assumeTrue("themed icons came with Android 13", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        assertNotNull(icon.monochrome)
    }

    /** The activities of this package that a launcher asking for [category] lists, in its order. */
    private fun entries(category: String): List<String> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(context.packageName)
        return packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.name }
    }
}

private val MAIN_ACTIVITY = MainActivity::class.java.name
