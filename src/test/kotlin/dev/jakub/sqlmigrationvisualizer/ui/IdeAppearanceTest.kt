package dev.jakub.sqlmigrationvisualizer.ui

import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdeAppearanceTest {

    @Test
    fun `new UI dark panel background replaces the brand surfaces`() {
        val variables = IdeAppearance(isDark = true, panelBackground = Color(0x2B2D30), border = Color(0x393B40)).cssVariables()

        assertEquals("#2b2d30", variables["--bg-primary"])
        assertEquals("#393b40", variables["--border-default"])
        assertEquals("#a3aec2", variables["--text-muted"])
        assertTrue(variables.getValue("--bg-secondary") != "#2b2d30")
    }

    @Test
    fun `new UI light panel background replaces the brand surfaces`() {
        val variables = IdeAppearance(isDark = false, panelBackground = Color(0xF7F8FA)).cssVariables()

        assertEquals("#f7f8fa", variables["--bg-primary"])
        assertEquals("#ffffff", variables["--bg-secondary"])
    }

    @Test
    fun `a ground too mid-toned for the brand text keeps the plugin's own surfaces`() {
        val darcula = IdeAppearance(isDark = true, panelBackground = Color(0x3C3F41)).cssVariables()
        val greyLight = IdeAppearance(isDark = false, panelBackground = Color(0xE0E0E0)).cssVariables()

        assertNull(darcula["--bg-primary"])
        assertNull(greyLight["--bg-primary"])
    }

    @Test
    fun `the classic Light theme's grey is adopted`() {
        val variables = IdeAppearance(isDark = false, panelBackground = Color(0xF2F2F2)).cssVariables()

        assertEquals("#f2f2f2", variables["--bg-primary"])
    }

    @Test
    fun `a light panel under a dark editor scheme is not adopted`() {
        val variables = IdeAppearance(isDark = true, panelBackground = Color(0xF7F8FA)).cssVariables()

        assertFalse(variables.containsKey("--bg-primary"))
    }

    @Test
    fun `every adopted ground keeps brand text at 4_5 to 1`() {
        for (ground in listOf(0x1E1F22, 0x2B2D30, 0x000000)) {
            val variables = IdeAppearance(isDark = true, panelBackground = Color(ground)).cssVariables()
            val surfaces = listOf("--bg-primary", "--bg-secondary", "--bg-tertiary").map { Color.decode(variables.getValue(it)) }
            IdeAppearance.DARK.textColors.forEach { text ->
                surfaces.forEach { assertTrue(IdeAppearance.contrast(text, it) >= IdeAppearance.MIN_TEXT_CONTRAST) }
            }
        }
    }

    @Test
    fun `IDE fonts are quoted and Java logical fonts are skipped`() {
        val variables = IdeAppearance(isDark = true, uiFontFamily = "Inter", editorFontFamily = "JetBrains Mono").cssVariables()
        assertEquals("'Inter'", variables["--ide-font-sans"])
        assertEquals("'JetBrains Mono'", variables["--ide-font-mono"])

        assertNull(IdeAppearance.safeFontFamily("Dialog"))
        assertNull(IdeAppearance.safeFontFamily("Evil'); body{}"))
        assertEquals(".AppleSystemUIFont", IdeAppearance.safeFontFamily(".AppleSystemUIFont"))
    }

    @Test
    fun `no panel background means no surface overrides`() {
        val variables = IdeAppearance(isDark = false).cssVariables()

        assertTrue(variables.isEmpty())
    }

    @Test
    fun `palette matches the light and dark tokens in styles css`() {
        val css = javaClass.getResource("/web/styles.css")!!.readText()
        val lightBlock = css.substringAfter("[data-theme=\"light\"] {").substringBefore("}")
        val darkBlock = css.substringAfter(":root {").substringBefore("[data-theme=\"light\"]")

        fun token(block: String, name: String) =
            Regex("--$name:\\s*(#[0-9A-Fa-f]{6});").find(block)!!.groupValues[1].lowercase()

        with(IdeAppearance.LIGHT) {
            assertEquals(token(lightBlock, "text-primary"), IdeAppearance.hex(textPrimary))
            assertEquals(token(lightBlock, "text-secondary"), IdeAppearance.hex(textSecondary))
            assertEquals(token(lightBlock, "text-muted"), IdeAppearance.hex(textMuted))
            assertEquals(token(lightBlock, "accent-primary"), IdeAppearance.hex(accentPrimary))
            assertEquals(token(lightBlock, "color-success"), IdeAppearance.hex(success))
            assertEquals(token(lightBlock, "color-warning"), IdeAppearance.hex(warning))
            assertEquals(token(lightBlock, "color-error"), IdeAppearance.hex(error))
        }
        with(IdeAppearance.DARK) {
            assertEquals(token(darkBlock, "text-primary"), IdeAppearance.hex(textPrimary))
            assertEquals(token(darkBlock, "text-secondary"), IdeAppearance.hex(textSecondary))
            assertEquals(token(darkBlock, "accent-primary-hover"), IdeAppearance.hex(accentPrimary))
            assertEquals(token(darkBlock, "color-success"), IdeAppearance.hex(success))
            assertEquals(token(darkBlock, "color-warning"), IdeAppearance.hex(warning))
            assertEquals(token(darkBlock, "color-error"), IdeAppearance.hex(error))
        }
    }

    @Test
    fun `sql and status colours keep readable contrast on the light and dark surfaces`() {
        val css = javaClass.getResource("/web/styles.css")!!.readText()
        val dark = css.substringAfter(":root {").substringBefore("[data-theme=\"light\"]")
        val light = css.substringAfter("[data-theme=\"light\"] {").substringBefore("}")
        val names = listOf("accent-secondary", "color-success", "color-warning", "color-error", "color-info") +
            listOf("keyword", "string", "number", "type", "function", "comment", "table").map { "sql-$it" }

        fun token(block: String, name: String) =
            Color.decode(Regex("--$name:\\s*(#[0-9A-Fa-f]{6});").find(block)!!.groupValues[1])

        val tooFaint = listOf("light" to light, "dark" to dark).flatMap { (theme, block) ->
            listOf("bg-primary", "bg-secondary", "bg-tertiary").flatMap { ground ->
                names.filter { IdeAppearance.contrast(token(block, it), token(block, ground)) < IdeAppearance.MIN_TEXT_CONTRAST }
                    .map { "$theme: $it on $ground" }
            }
        }
        assertEquals(emptyList(), tooFaint)
    }
}
