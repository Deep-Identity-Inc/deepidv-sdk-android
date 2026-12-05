package com.deepidv.ui.components.kit

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class KitGeometryTest {
    @Test
    fun `tick goes from the left middle down then up to the top right`() =
        assertEquals(
            listOf(Offset(0f, 55f), Offset(36f, 100f), Offset(100f, 0f)),
            tickPoints(Size(100f, 100f)),
        )

    @Test
    fun `swiftui springs convert to compose stiffness`() {
        assertEquals(157.91f, springStiffness(0.5), 0.01f)
        assertEquals(194.96f, springStiffness(0.45), 0.01f)
    }

    @Test
    fun `a determinate bar never shrinks below 6dp nor overflows`() {
        assertEquals(6.dp, determinateWidth(160.dp, 0f))
        assertEquals(80.dp, determinateWidth(160.dp, 0.5f))
        assertEquals(160.dp, determinateWidth(160.dp, 1.4f))
        assertEquals(4.dp, determinateWidth(4.dp, 0f))
    }
}
