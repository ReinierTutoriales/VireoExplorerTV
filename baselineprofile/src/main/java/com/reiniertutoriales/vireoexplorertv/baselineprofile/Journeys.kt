package com.reiniertutoriales.vireoexplorertv.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

internal const val TARGET_PACKAGE = "com.reiniertutoriales.vireoexplorertv"
private const val WAIT_MS = 10_000L

/** All-files access lets "Internal" list /sdcard as on a configured TV; granted with the shell's AppOps role. */
internal fun MacrobenchmarkScope.allowStorage() {
    device.executeShellCommand("appops set --uid $TARGET_PACKAGE MANAGE_EXTERNAL_STORAGE allow")
}

internal fun MacrobenchmarkScope.waitForHome() {
    check(device.wait(Until.hasObject(By.text("Internal")), WAIT_MS)) { "Explorer home did not appear" }
}

private fun MacrobenchmarkScope.open(label: String, expected: String) {
    checkNotNull(device.wait(Until.findObject(By.text(label)), WAIT_MS)) { "Missing $label" }.click()
    check(device.wait(Until.hasObject(By.text(expected)), WAIT_MS)) { "$label did not show $expected" }
}

/** Startup, then the D-pad paths every viewer uses: a folder grid, the network screen and the cleaner. */
internal fun MacrobenchmarkScope.browseJourney() {
    waitForHome()
    open("Internal", "Download")
    repeat(6) { device.pressDPadDown() }
    device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 1f)
    device.waitForIdle()
    device.pressBack()
    waitForHome()
    open("Local network", "Manual SMB connection")
    device.pressBack()
    waitForHome()
    device.pressDPadLeft()
    open("Cleaner", "Applications")
    device.pressBack()
    waitForHome()
}
