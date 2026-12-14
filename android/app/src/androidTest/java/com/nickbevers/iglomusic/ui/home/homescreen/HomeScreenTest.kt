package com.nickbevers.iglomusic.ui.home.homescreen

import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nickbevers.iglomusic.MainActivity
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.ui.library.SearchTestServer
import com.nickbevers.iglomusic.withTestLibraryConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @Test
    fun offlineNoticeIsPoliteAndDownloadsStaysInTheNavigation() = withTestLibraryConnection(
        LibraryAddress.parse("http://127.0.0.1:1"),
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        val automation = instrumentation.uiAutomation
        ActivityScenario.launch(MainActivity::class.java).use {
            val text = context.getString(R.string.offline_library_notice)
            val deadline = SystemClock.uptimeMillis() + 5_000
            do {
                val nodes = descendants(automation.rootInActiveWindow).toList()
                val notice = nodes.firstOrNull { it.text?.toString() == text }
                if (notice != null) {
                    assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, notice.liveRegion)
                    assertFalse(notice.isClickable)
                    val downloadedFilter = context.getString(R.string.download_done)
                    assertFalse(nodes.any {
                        it.text?.toString() == downloadedFilter || it.contentDescription?.toString() == downloadedFilter
                    })
                    assertTrue(nodes.any { it.text?.toString() == context.getString(R.string.downloads_tab) })
                    return@withTestLibraryConnection
                }
                SystemClock.sleep(50)
            } while (SystemClock.uptimeMillis() < deadline)
            error("The offline notice was missing.")
        }
    }

    @Test
    fun albumTileLongPressOpensItsSheetBeforeNavigation() = SearchTestServer(withAddedDates = true).use { server ->
        withTestLibraryConnection(server.address) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            ActivityScenario.launch(MainActivity::class.java).use {
                val tile = awaitNode { node ->
                    node.isLongClickable && node.contentDescription?.toString()?.contains("Record") == true
                }
                assertTrue(tile.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
                val open = awaitNode { node ->
                    val label = context.getString(R.string.item_go_to_album)
                    node.isClickable && (node.text?.toString() == label || node.contentDescription?.toString() == label)
                }
                assertTrue(open.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { node -> node.text?.toString() == "Album detail" }
            }
        }
    }

    private fun awaitNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            descendants(automation.rootInActiveWindow).firstOrNull(matches)?.let { return it }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error("The expected accessibility node was missing.")
    }

    private fun descendants(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (index in 0 until node.childCount) yieldAll(descendants(node.getChild(index)))
        }
    }
}
