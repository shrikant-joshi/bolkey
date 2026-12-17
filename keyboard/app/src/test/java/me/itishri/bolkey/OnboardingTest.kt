package me.itishri.bolkey

import android.content.Intent
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/** First-run setup at each step. The state is fixed by hand, since tests cannot change the system. */
class OnboardingTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    private val host = object : SettingsHost {
        override fun open(intent: Intent) {}
        override fun pickFolder(requestCode: Int) {}
        override fun askMic() {}
        override fun restart() {}
        override fun runOnUi(f: () -> Unit) = f()
    }

    private fun shot(name: String, s: Onboarding.State) =
        paparazzi.snapshot(Onboarding(paparazzi.context, host, { s }) {}.root, name)

    @Test fun start() = shot("onboarding_1_enable", Onboarding.State(false, false, false, false))
    @Test fun mic() = shot("onboarding_3_mic", Onboarding.State(true, true, false, false))
    @Test fun model() = shot("onboarding_4_model", Onboarding.State(true, true, true, false, free = 41_300_000_000L))
    @Test fun lowSpace() = shot("onboarding_4_low_space", Onboarding.State(true, true, true, false, free = 600_000_000L))
    @Test fun tightSpace() = shot("onboarding_4_tight_space", Onboarding.State(true, true, true, false, free = 1_500_000_000L))
    @Test fun downloading() = shot("onboarding_4_downloading", Onboarding.State(true, true, true, false, progress = 0.42f))
    @Test fun waiting() = shot("onboarding_4_wifi", Onboarding.State(true, true, true, false, progress = 0.1f, problem = "waiting for Wi-Fi"))
    @Test fun ready() = shot("onboarding_done", Onboarding.State(true, true, true, true))
}
