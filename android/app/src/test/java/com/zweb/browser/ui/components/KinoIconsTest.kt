package com.zweb.browser.ui.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KinoIconsTest {

    private fun allIcons(): Map<String, ImageVector> = mapOf(
        "Shield" to KinoIcons.Shield,
        "ShieldCheck" to KinoIcons.ShieldCheck,
        "Star" to KinoIcons.Star,
        "StarFilled" to KinoIcons.StarFilled,
        "Bookmarks" to KinoIcons.Bookmarks,
        "Download" to KinoIcons.Download,
        "Search" to KinoIcons.Search,
        "FindInPage" to KinoIcons.FindInPage,
        "Desktop" to KinoIcons.Desktop,
        "Incognito" to KinoIcons.Incognito,
        "Settings" to KinoIcons.Settings,
        "History" to KinoIcons.History,
        "Home" to KinoIcons.Home,
        "ArrowBack" to KinoIcons.ArrowBack,
        "ArrowForward" to KinoIcons.ArrowForward,
        "ChevronLeft" to KinoIcons.ChevronLeft,
        "ChevronRight" to KinoIcons.ChevronRight,
        "Refresh" to KinoIcons.Refresh,
        "Close" to KinoIcons.Close,
        "Plus" to KinoIcons.Plus,
        "MoreVert" to KinoIcons.MoreVert,
        "Power" to KinoIcons.Power,
        "Fullscreen" to KinoIcons.Fullscreen,
        "Pip" to KinoIcons.Pip,
        "Lock" to KinoIcons.Lock,
        "LockOpen" to KinoIcons.LockOpen,
        "Fingerprint" to KinoIcons.Fingerprint,
        "Ban" to KinoIcons.Ban,
        "LinkOff" to KinoIcons.LinkOff,
        "Globe" to KinoIcons.Globe,
        "Sliders" to KinoIcons.Sliders,
        "Trash" to KinoIcons.Trash,
        "CloudUpload" to KinoIcons.CloudUpload,
        "Headphones" to KinoIcons.Headphones,
        "Smartphone" to KinoIcons.Smartphone,
        "Gauge" to KinoIcons.Gauge,
        "Bolt" to KinoIcons.Bolt,
        "Info" to KinoIcons.Info,
        "Tv" to KinoIcons.Tv,
        "SmartDisplay" to KinoIcons.SmartDisplay,
        "TouchApp" to KinoIcons.TouchApp,
        "FormatSize" to KinoIcons.FormatSize,
        "Palette" to KinoIcons.Palette,
        "DarkMode" to KinoIcons.DarkMode,
        "Cookie" to KinoIcons.Cookie,
        "SystemUpdate" to KinoIcons.SystemUpdate,
        "Translate" to KinoIcons.Translate,
    )

    private fun collectVectorPaths(group: VectorGroup, out: MutableList<VectorPath>) {
        for (node in group) {
            when (node) {
                is VectorPath -> out.add(node)
                is VectorGroup -> collectVectorPaths(node, out)
            }
        }
    }

    @Test
    fun allIconsHaveValidMaterialRoundedVectorGeometry() {
        val icons = allIcons()
        assertEquals(47, icons.size)

        icons.forEach { (name, icon) ->
            assertTrue("$name name must not be blank", icon.name.isNotBlank())
            assertEquals("$name defaultWidth should be 24.dp", 24.dp, icon.defaultWidth)
            assertEquals("$name defaultHeight should be 24.dp", 24.dp, icon.defaultHeight)
            assertEquals("$name viewportWidth should be 24f", 24f, icon.viewportWidth)
            assertEquals("$name viewportHeight should be 24f", 24f, icon.viewportHeight)

            val paths = mutableListOf<VectorPath>()
            collectVectorPaths(icon.root, paths)
            assertTrue("$name should contain at least 1 VectorPath", paths.isNotEmpty())
            assertTrue(
                "$name should have at least 1 non-empty pathData",
                paths.any { it.pathData.isNotEmpty() },
            )
        }
    }

    @Test
    fun pairedIconsAreDistinct() {
        assertNotEquals(KinoIcons.Star, KinoIcons.StarFilled)
        assertNotEquals(KinoIcons.Lock, KinoIcons.LockOpen)
        assertNotEquals(KinoIcons.ArrowBack, KinoIcons.ArrowForward)
        assertNotEquals(KinoIcons.ChevronLeft, KinoIcons.ChevronRight)
        assertNotEquals(KinoIcons.Shield, KinoIcons.ShieldCheck)
        assertNotEquals(KinoIcons.Tv, KinoIcons.SmartDisplay)
    }
}
