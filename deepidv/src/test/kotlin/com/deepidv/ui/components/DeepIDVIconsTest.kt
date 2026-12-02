package com.deepidv.ui.components

import androidx.compose.ui.unit.dp
import com.deepidv.ui.components.icons.DeepIDVIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeepIDVIconsTest {
    @Test
    fun `every icon is a 24dp vector with a path`() {
        assertEquals(12, DeepIDVIcons.all.size)
        DeepIDVIcons.all.forEach {
            assertEquals(24f, it.viewportWidth)
            assertEquals(24.dp, it.defaultWidth)
            assertTrue(it.root.size > 0)
        }
    }
}
