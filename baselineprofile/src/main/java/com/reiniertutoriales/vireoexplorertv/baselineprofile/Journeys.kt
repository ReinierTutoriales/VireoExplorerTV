package com.reiniertutoriales.vireoexplorertv.baselineprofile

import android.view.accessibility.AccessibilityNodeInfo
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

internal const val TARGET_PACKAGE = "com.reiniertutoriales.vireoexplorertv"
private const val WAIT_MS = 10_000L

/** All-files access lets "Internal" list /sdcard as on a configured TV; granted with the shell's AppOps role. */
internal fun MacrobenchmarkScope.allowStorage() {
    device.executeShellCommand("appops set --uid $TARGET_PACKAGE MANAGE_EXTERNAL_STORAGE allow")
}

private fun MacrobenchmarkScope.expect(label: String) {
    check(device.wait(Until.hasObject(By.text(label)), WAIT_MS)) {
        "Missing $label. Visible: " + device.findObjects(By.textContains("")).map { it.text }
    }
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
    device.waitForIdle()
    // Compose exposes the drawer label and its clickable row as separate nodes.
    val root = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)
    fun findRow(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.text?.toString() == "Cleaner" || node.contentDescription?.toString() == "Cleaner") {
            return generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findRow(child)?.let { return it }
        }
        return null
    }
    val row = findRow(root)
    checkNotNull(row) { "No clickable Cleaner row" }
    check(row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Cleaner action rejected" }
    expect("Applications")
}

internal fun MacrobenchmarkScope.browseJourney() {
    waitForHome()
    openCleaner()
    device.pressBack()
    waitForHome()
    device.pressDPadCenter()
    expect("000-Profile-1")
    repeat(6) { device.pressDPadDown() }
    device.waitForIdle()
    device.pressBack()
    waitForHome()
    // Home keeps the drives on one row: Internal, USB, Local network.
    repeat(2) { device.pressDPadRight() }
    device.pressDPadCenter()
    expect("Manual SMB connection")
    device.pressBack()
    waitForHome()
}
