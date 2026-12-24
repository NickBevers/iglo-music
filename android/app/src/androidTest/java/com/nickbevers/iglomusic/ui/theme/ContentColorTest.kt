package com.nickbevers.iglomusic.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ContentColorTest {
    @get:Rule
    val compose = createComposeRule()

    // Outside a Surface, text and icons take LocalContentColor. It must follow the theme.
    @Test
    fun contentColorFollowsTheTheme() {
        for (dark in listOf(true, false)) {
            var content = Color.Unspecified
            var expected = Color.Unspecified
            compose.setContent {
                IgloTheme(dark = dark) {
                    content = LocalContentColor.current
                    expected = MaterialTheme.colorScheme.onBackground
                }
            }
            compose.waitForIdle()
            assertEquals("dark=$dark", expected, content)
        }
    }
}
