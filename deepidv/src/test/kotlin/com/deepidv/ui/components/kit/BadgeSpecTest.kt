package com.deepidv.ui.components.kit

import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.theme.DeepIDVColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BadgeSpecTest {
    private val c = DeepIDVColors.Brand

    @Test
    fun `badges map to the iOS symbol and colours`() {
        assertEquals(SymbolBadgeSpec(DeepIDVIcons.PriorityHigh, c.warning, c.onWarning), StatusBadge.Warning.symbolSpec(c))
        assertEquals(SymbolBadgeSpec(DeepIDVIcons.Refresh, c.primary, c.onPrimary), StatusBadge.Retry.symbolSpec(c))
        assertEquals(SymbolBadgeSpec(DeepIDVIcons.PhotoCamera, c.primary, c.onPrimary), StatusBadge.Camera.symbolSpec(c))
        assertNull(StatusBadge.Success.symbolSpec(c))
        assertNull(StatusBadge.Working(DeepIDVIcons.Sync).symbolSpec(c))
    }

    @Test
    fun `progress tones use the theme colours`() {
        assertEquals(c.grey.s50, ProgressTone.IDLE.color(c))
        assertEquals(c.primary, ProgressTone.ACTIVE.color(c))
        assertEquals(c.warning, ProgressTone.WARNING.color(c))
        assertEquals(c.error, ProgressTone.ERROR.color(c))
        assertEquals(c.success, ProgressTone.SUCCESS.color(c))
    }
}
