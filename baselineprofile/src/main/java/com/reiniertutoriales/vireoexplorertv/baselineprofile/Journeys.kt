package com.reiniertutoriales.vireoexplorertv.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

internal const val TARGET_PACKAGE = "com.reiniertutoriales.vireoexplorertv"
private const val WAIT_MS = 10_000L

/** All-files access lets "Internal" list /sdcard as on a configured TV; granted with the shell's AppOps role. */
internal fun MacrobenchmarkScope.allowStorage() {
    device.executeShellCommand("appops set --uid $TARGET_PACKAGE MANAGE_EXTERNAL_STORAGE allow")
}

private fun MacrobenchmarkScope.expect(label: String) {
    check(device.wait(Until.hasObject(By.text(label)), WAIT_MS)) { "Missing $label" }
}

internal fun MacrobenchmarkScope.waitForHome() {
    // Internal is also the folder title. Wait for the home tiles and their initial focus.
    expect("Local network")
    expect("Internal")
    device.waitForIdle()
}

private fun MacrobenchmarkScope.openCleaner() {
    device.pressDPadLeft()
    expect("Cleaner")
    // The drawer can restore focus to a previously visited destination.
    repeat(8) {
        device.waitForIdle()
        val focused = checkNotNull(device.findObject(By.focused(true))) { "Drawer lost focus" }
        if (focused.text == "Cleaner" || focused.hasObject(By.text("Cleaner"))) {
            device.pressDPadCenter()
            expect("Applications")
            return
        }
        val target = checkNotNull(device.findObject(By.text("Cleaner"))) { "Drawer closed" }
        if (focused.visibleBounds.centerY() < target.visibleBounds.centerY()) {
            device.pressDPadDown()
        } else {
            device.pressDPadUp()
        }
    }
    error("Cleaner did not receive D-pad focus")
}

internal fun MacrobenchmarkScope.browseJourney() {
    waitForHome()
    device.pressDPadCenter()
    expect("000-Profile-1")
    repeat(6) { device.pressDPadDown() }
    device.waitForIdle()
    device.pressBack()
    waitForHome()
    device.pressDPadDown()
    device.pressDPadCenter()
    expect("Manual SMB connection")
    device.pressBack()
    waitForHome()
    openCleaner()
    device.pressBack()
    waitForHome()
}
