package art.calebstew.launcher.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the classes and methods home uses on start-up and in everyday use, which become
 * app/src/main/generated/baselineProfiles/baseline-prof.txt (compiled ahead of time on install).
 *
 * Run on the emulator (see "Baseline profile" in docs/DEVELOPMENT.md):
 * `scripts/emulator.sh profile`, i.e. `./gradlew :app:generateBaselineProfile`.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = targetPackage,
    ) {
        startHome()
        useHome()
    }
}
