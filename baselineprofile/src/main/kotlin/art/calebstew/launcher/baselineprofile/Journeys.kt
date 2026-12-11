package art.calebstew.launcher.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

/**
 * The app under test: the nonMinifiedRelease or benchmarkRelease build that the
 * baselineprofile plugin installs (`art.calebstew.launcher.benchmark`).
 */
val targetPackage: String =
    InstrumentationRegistry.getArguments().getString("androidx.benchmark.targetPackageName")
        ?: error("androidx.benchmark.targetPackageName not passed (run through Gradle)")

private const val TIMEOUT_MS = 5_000L

/** Start home from cold and wait for its first frame and the search pill. */
fun MacrobenchmarkScope.startHome() {
    pressHome()
    startActivityAndWait()
    device.wait(Until.hasObject(By.pkg(packageName).desc(SEARCH_HINT)), TIMEOUT_MS)
}

/**
 * What people do on home: swipe between pages, open and scroll the drawer, search, long-press
 * an app for its menu, open the home menu and the widget picker. Every step is best effort
 * (a missing element skips it): the profile should still be generated if the UI moves a bit.
 */
fun MacrobenchmarkScope.useHome() {
    val w = device.displayWidth
    val h = device.displayHeight

    // Pages: right and back. With one page this still runs the pager's gesture code.
    repeat(2) { device.swipe(w * 4 / 5, h / 2, w / 5, h / 2, 10); device.waitForIdle() }
    repeat(2) { device.swipe(w / 5, h / 2, w * 4 / 5, h / 2, 10); device.waitForIdle() }

    // The drawer: swipe up, fling down the list and back.
    device.swipe(w / 2, h * 4 / 5, w / 2, h / 5, 15)
    device.wait(Until.hasObject(By.pkg(packageName).text(DRAWER_FIRST_APP)), TIMEOUT_MS)
    device.waitForIdle()
    device.findObject(By.pkg(packageName).scrollable(true))?.let { list ->
        list.setGestureMargin(w / 10)
        list.fling(Direction.DOWN)
        list.fling(Direction.UP)
    } ?: run {
        device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 10)
        device.swipe(w / 2, h / 4, w / 2, h * 3 / 4, 10)
    }

    // Long-press an app in the drawer for its menu, then close it.
    device.findObject(By.pkg(packageName).text(DRAWER_FIRST_APP))?.let { app ->
        app.longClick()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }

    // Search: typing filters apps, shortcuts and the calculator as you go. Swiping the drawer
    // open leaves the field unfocused (unless the setting says otherwise, #123), and scrolling
    // unfocuses it anyway: found by class rather than focus.
    device.findObject(By.pkg(packageName).clazz("android.widget.EditText"))?.let { field ->
        for (query in listOf("c", "cl", "clo", "12*3")) {
            field.text = query
            device.waitForIdle()
        }
    }
    // Back to home. Not with Back: here (not the default home app) one Back too many leaves
    // the app. A home intent, as the Home button sends, closes the drawer either way.
    device.executeShellCommand(
        "am start -W -a android.intent.action.MAIN -c android.intent.category.HOME " +
            "-n $packageName/art.calebstew.launcher.MainActivity",
    )
    device.wait(Until.hasObject(By.pkg(packageName).desc(SEARCH_HINT)), TIMEOUT_MS)
    device.waitForIdle()

    // The home menu (long-press an empty spot above the apps), then the widget picker.
    device.executeShellCommand("input swipe ${w / 2} ${h / 5} ${w / 2} ${h / 5} 1200")
    device.wait(Until.findObject(By.pkg(packageName).text(WIDGETS)), TIMEOUT_MS)?.let { item ->
        item.click()
        device.wait(Until.hasObject(By.pkg(packageName).text(WIDGETS)), TIMEOUT_MS)
        device.waitForIdle()
        device.findObject(By.pkg(packageName).scrollable(true))?.fling(Direction.DOWN)
        device.pressBack()
        device.waitForIdle()
    }
}

/** The English strings these journeys look for (app/src/main/res/values/strings.xml). */
private const val SEARCH_HINT = "Search your phone and more"
private const val WIDGETS = "Widgets"

/** An app every Google emulator image has, so it's in the drawer. */
private const val DRAWER_FIRST_APP = "Calendar"
