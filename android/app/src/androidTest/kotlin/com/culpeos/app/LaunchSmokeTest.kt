package com.culpeos.app

import android.app.Instrumentation
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launch smoke test: catches the "hard crash on open" class of failures —
 * SoLoader DSO errors, JNI registration problems, missing native libs — that
 * kill the process during Application/Activity startup.
 *
 * JS-level tests (Jest) can never catch these: they never execute the native
 * side. Only running the real APK on a real Android system does. CI runs this
 * on a Gradle-managed emulator (pixel7api34DebugAndroidTest).
 *
 * Deliberately framework-minimal: no dependency on app UI or GraphQL — the
 * app only has to survive startup, which is exactly what broke with the
 * RN 0.89 upgrade (libfbjni.so vanished from the DSO resolution path).
 *
 * Note on the process-death case: this test itself runs inside the app's
 * process, so a startup crash that kills the process kills the test run too —
 * Gradle reports it as a crashed instrumentation. The explicit crash-buffer
 * sweep below additionally catches fatal exceptions on threads that would
 * otherwise be swallowed, plus ANRs logged as fatal.
 */
@RunWith(AndroidJUnit4::class)
class LaunchSmokeTest {

  @Test
  fun launchesWithoutFatalException() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val pid = Process.myPid()

    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      // Native init (SoLoader, Hermes, JNI registration) runs during
      // Application.onCreate and Activity startup. Give the process a window
      // in which a latent crash would land.
      Thread.sleep(SETTLE_MS)

      // Reaching this line already proves the process survived startup; this
      // asserts the launcher activity came up and stays resumed as well.
      assertEquals(
          "MainActivity did not reach RESUMED — startup stalled or crashed",
          Lifecycle.State.RESUMED,
          scenario.state,
      )

      // The pid is unique to this process launch, so any fatal block in the
      // crash buffer naming it is ours, regardless of pre-existing entries.
      val fatalForOurPid = "FATAL EXCEPTION[\\s\\S]*?Process: $appName, PID: $pid".toRegex()
      assertFalse(
          "Startup produced a fatal exception",
          fatalForOurPid.containsMatchIn(readCrashBuffer(instrumentation)),
      )
    }
  }

  private val appName: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.packageName

  /**
   * Reads the logcat *crash* buffer via the instrumentation's UiAutomation,
   * which carries shell-level log permissions the app process itself lacks.
   */
  private fun readCrashBuffer(instrumentation: Instrumentation): String {
    val fd = instrumentation.uiAutomation.executeShellCommand("logcat -d -b crash")
    return ParcelFileDescriptor.AutoCloseInputStream(fd).use { stream ->
      stream.bufferedReader().readText()
    }
  }

  private companion object {
    const val SETTLE_MS = 5_000L
  }
}
