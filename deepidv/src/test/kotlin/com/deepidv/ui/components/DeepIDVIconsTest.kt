package com.deepidv.ui.components

import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import com.deepidv.ui.components.icons.DeepIDVIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeepIDVIconsTest {
    @Test
    fun `every icon is a 24dp vector with a path`() {
        assertEquals(24, DeepIDVIcons.all.size)
        DeepIDVIcons.all.forEach {
            assertEquals(24f, it.viewportWidth)
            assertEquals(24.dp, it.defaultWidth)
            assertTrue(it.root.size > 0)
        }
    }

    // Path command counts of androidx material-icons 1.7.8 (Filled.<name>),
    // counted from the library's builder calls. A mangled join between two
    // path fragments changes the number of parsed commands.
    private val referenceNodeCounts = mapOf(
        "Lock" to 28,
        "Security" to 17,
        "Sync" to 22,
        "VerifiedUser" to 16,
        "Face" to 27,
        "Badge" to 47,
        "Send" to 7,
        "PriorityHigh" to 9,
        "Refresh" to 15,
        "PhotoCamera" to 24,
        "Close" to 13,
        "AccountBox" to 25,
        "HelpOutline" to 28,
        "WbSunny" to 54,
        "AutoAwesome" to 30,
        "CenterFocusStrong" to 42,
        "PanTool" to 29,
        "Verified" to 30,
        "CheckCircle" to 14,
        "Warning" to 17,
        "Report" to 22,
        "ChevronRight" to 7,
        "Check" to 7,
        "ArrowUpward" to 11,
    )

    @Test
    fun `the icon set has the new arrow`() {
        assertTrue(DeepIDVIcons.ArrowUpward in DeepIDVIcons.all)
        assertEquals("ArrowUpward", DeepIDVIcons.ArrowUpward.name)
    }

    @Test
    fun `icon paths parse to the reference command counts`() {
        assertEquals(referenceNodeCounts.keys, DeepIDVIcons.all.map { it.name }.toSet())
        DeepIDVIcons.all.forEach { icon ->
            val nodes = icon.root.map { (it as VectorPath).pathData.size }.sum()
            assertEquals(referenceNodeCounts.getValue(icon.name), nodes, icon.name)
        }
    }
}
