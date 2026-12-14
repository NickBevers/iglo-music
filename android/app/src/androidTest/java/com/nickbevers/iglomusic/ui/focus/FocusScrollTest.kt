package com.nickbevers.iglomusic.ui.focus

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.hiddenlayer.hiddenLayer
import com.nickbevers.iglomusic.ui.library.trackrow.TrackRow
import com.nickbevers.iglomusic.ui.playback.TrackPlayback
import com.nickbevers.iglomusic.ui.theme.IgloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FocusScrollTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var focus: FocusManager
    private lateinit var list: LazyListState
    private var focused by mutableIntStateOf(-1)

    private fun setSongList() {
        rule.setContent {
            IgloTheme(dark = false) {
                focus = LocalFocusManager.current
                list = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().height(400.dp), state = list) {
                    itemsIndexed(List(40) { "Song $it" }) { index, title ->
                        Box(Modifier.onFocusChanged { if (it.hasFocus) focused = index }) {
                            TrackRow(
                                title = title,
                                artist = "Artist",
                                album = null,
                                duration = 180.0,
                                downloaded = false,
                                number = index + 1,
                                first = index == 0,
                                last = index == 39,
                                playback = TrackPlayback(nowPlaying = false, unavailable = null, play = {}),
                                onOpenMenu = {},
                                menu = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private fun offset() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

    // Each song row holds two focus targets: the row and its dots. Move until the next row has focus.
    private fun move(direction: FocusDirection) {
        val start = focused
        repeat(4) {
            rule.runOnIdle { focus.moveFocus(direction) }
            rule.waitForIdle()
            if (focused != start) return
        }
    }

    private fun focusedItem() = list.layoutInfo.visibleItemsInfo.first { it.index == focused }

    @Test
    fun theViewportStaysStillUntilTheFocusedRowCrossesAnEdge() {
        setSongList()
        rule.runOnIdle { focus.moveFocus(FocusDirection.Enter) }
        rule.waitForIdle()
        if (focused < 0) move(FocusDirection.Down)
        assertEquals(0, focused)

        // Down through the rows on screen: the viewport does not move.
        val start = offset()
        while (true) {
            val before = offset()
            move(FocusDirection.Down)
            if (offset() != before) break
            assertEquals(start, offset())
        }
        // The first scroll reveals the new row just enough: it ends at the bottom edge.
        val afterDown = offset()
        assertNotEquals(start, afterDown)
        val bottom = focusedItem()
        assertEquals(list.layoutInfo.viewportEndOffset, bottom.offset + bottom.size)

        // The first Up after a Down scroll keeps the viewport where it is.
        move(FocusDirection.Up)
        assertEquals(afterDown, offset())

        // Up through the rows on screen: still no scroll, until a row crosses the top edge.
        while (focusedItem().offset > list.layoutInfo.viewportStartOffset) {
            val before = offset()
            move(FocusDirection.Up)
            if (offset() != before) break
            assertEquals(afterDown, offset())
        }
        move(FocusDirection.Up)
        assertNotEquals(afterDown, offset())
        // The row that crossed the top edge is revealed just enough: it starts at the top edge.
        assertEquals(list.layoutInfo.viewportStartOffset, focusedItem().offset)
    }

    @Test
    fun focusSkipsAHiddenLayerAndLeavesItWhenItHides() {
        var hidden by mutableStateOf(false)
        var underFocused = false
        var topFocused = false
        val top = FocusRequester()
        rule.setContent {
            focus = LocalFocusManager.current
            Box {
                Box(Modifier.hiddenLayer(hidden, top)) {
                    Box(Modifier.size(48.dp).onFocusChanged { underFocused = it.isFocused }.focusable())
                }
                if (hidden) {
                    Box(Modifier.size(48.dp).focusRequester(top).onFocusChanged { topFocused = it.isFocused }.focusable())
                }
            }
        }
        rule.runOnIdle { focus.moveFocus(FocusDirection.Enter) }
        rule.waitForIdle()
        if (!underFocused) rule.runOnIdle { focus.moveFocus(FocusDirection.Next) }
        rule.waitForIdle()
        assertTrue(underFocused)

        // The layer hides while it has focus: focus moves to the layer on top.
        rule.runOnIdle { hidden = true }
        rule.waitForIdle()
        assertFalse(underFocused)
        assertTrue(topFocused)

        // Moving focus never brings it back into the hidden layer.
        repeat(3) {
            rule.runOnIdle { focus.moveFocus(FocusDirection.Next) }
            rule.waitForIdle()
            assertFalse(underFocused)
        }
    }
}
