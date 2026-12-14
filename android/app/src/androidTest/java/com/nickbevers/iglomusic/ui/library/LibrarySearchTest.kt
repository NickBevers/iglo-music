package com.nickbevers.iglomusic.ui.library

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nickbevers.iglomusic.MainActivity
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.withTestLibraryConnection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.applicationContext
    private val automation get() = instrumentation.uiAutomation

    @Before
    fun enableWindowInspection() {
        val serviceInfo = automation.serviceInfo
        serviceInfo.flags = serviceInfo.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = serviceInfo
    }

    @Test
    fun libraryHasSearchActionAndOnlySearchScreenHasEditableField() = withTestLibraryConnection(
        LibraryAddress.parse("http://127.0.0.1:1"),
    ) {
        ActivityScenario.launch(MainActivity::class.java).use {
            click(context.getString(R.string.library_tab))
            awaitNode { node -> node.text?.toString() == context.getString(R.string.library_songs) }
            assertFalse(nodes().any { it.isEditable })
            click(context.getString(R.string.search_action))
            awaitNode { it.isEditable }
        }
    }

    @Test
    fun searchShowsAnEmptyPromptThenAHeadingAndNoResults() = withSearchServer { server ->
        server.emptySearch.set(true)
        click(context.getString(R.string.search_action))
        awaitNode { it.hasLabel(context.getString(R.string.search_empty_hint)) }
        enterQuery("Silence")
        val results = context.getString(R.string.search_results_for, "Silence")
        val noResults = awaitNode { it.hasLabel(context.getString(R.string.search_no_results)) }
        val heading = awaitNode { it.hasLabel(results) }
        val headingBounds = Rect().also(heading::getBoundsInScreen)
        val messageBounds = Rect().also(noResults::getBoundsInScreen)
        assertTrue(headingBounds.bottom <= messageBounds.top)
    }

    @Test
    fun openingAnAlbumAndGoingBackRestoresTheSearch() = withSearchServer { _ ->
        searchFor("Mix")
        awaitNode { it.hasLabel("Mix one") }
        click("Mix album", allowScroll = true)
        awaitNode { it.text?.toString() == "Album detail" }
        click(context.getString(R.string.go_back))
        awaitNode { it.isEditable && it.text?.toString() == "Mix" }
        awaitNode { it.hasLabel("Mix album") }
    }

    @Test
    fun songActionsOpenTheSameSheetFromMoreAndLongPress() = withSearchServer { _ ->
        searchFor("Mix")
        val more = context.getString(R.string.download_song_more, "Mix one")
        val save = context.getString(R.string.item_save_to_playlist)
        click(more)
        awaitNode { it.hasLabel("Artist · Record") }
        awaitNode { it.isClickable && it.hasLabel(save) }
        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        awaitCondition("The song sheet stayed open.") { nodes().none { it.isClickable && it.hasLabel(save) } }

        val row = awaitNode { it.isLongClickable && it.hasLabel("Mix one") }
        assertTrue(row.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        awaitNode { it.isClickable && it.hasLabel(save) }
        awaitNode { it.isClickable && it.hasLabel(context.getString(R.string.item_go_to_artist)) }
        click(context.getString(R.string.item_go_to_album), allowScroll = true)
        awaitNode { it.text?.toString() == "Album detail" }
    }

    @Test
    fun finishingTheLibraryConnectionFromSearchReturnsToTheSameQuery() = withSearchServer { server ->
        server.rejectSearch.set(true)
        searchFor("Mix")
        click(context.getString(R.string.library_token_change_action))
        server.rejectSearch.set(false)
        click(context.getString(R.string.library_test_action), allowScroll = true)
        awaitNode { it.text?.toString() == context.getString(R.string.library_connection_success) }
        click(context.getString(R.string.help_done))
        awaitNode { it.isEditable && it.text?.toString() == "Mix" }
        awaitNode { it.hasLabel("Mix album") }
    }

    @Test
    fun seeAllShowsTheFullGroupAndSystemBackRestoresThePreview() = withSearchServer { _ ->
        searchFor("Mix")
        val seeAllSongs = context.getString(R.string.search_see_all_group, context.getString(R.string.library_songs))
        click(seeAllSongs)
        awaitNode { it.hasLabel("Mix four") }
        awaitCondition("The keyboard stayed open.") {
            automation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }
        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        awaitNode { it.hasLabel(seeAllSongs) }
        assertFalse(nodes().any { it.hasLabel("Mix four") })
    }

    private fun withSearchServer(test: (SearchTestServer) -> Unit) {
        SearchTestServer().use { server ->
            withTestLibraryConnection(server.address) {
                ActivityScenario.launch(MainActivity::class.java).use { test(server) }
            }
        }
    }

    private fun searchFor(query: String) {
        click(context.getString(R.string.search_action))
        enterQuery(query)
    }

    private fun enterQuery(query: String) {
        val field = awaitNode { it.isEditable }
        val value = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value))
    }

    private fun click(label: String, allowScroll: Boolean = false) {
        awaitCondition("Expected action was missing: $label") {
            val nodes = nodes().toList()
            val node = nodes.firstOrNull { it.isClickable && it.isEnabled && it.hasLabel(label) }
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                if (allowScroll) nodes.firstOrNull { it.isScrollable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                false
            }
        }
    }

    private fun AccessibilityNodeInfo.hasLabel(label: String): Boolean =
        text?.toString()?.contains(label) == true || contentDescription?.toString()?.contains(label) == true

    private fun awaitNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        var node: AccessibilityNodeInfo? = null
        awaitCondition("Expected accessibility node was missing.") {
            node = nodes().firstOrNull(matches)
            node != null
        }
        return checkNotNull(node)
    }

    private fun awaitCondition(message: String, ready: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            if (ready()) return
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error(message)
    }

    private fun nodes(): Sequence<AccessibilityNodeInfo> =
        automation.windows.asSequence()
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() == context.packageName }
            .flatMap(::descendants)

    private fun descendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(descendants(it)) }
    }
}
