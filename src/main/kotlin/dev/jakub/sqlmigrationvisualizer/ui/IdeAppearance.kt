package dev.jakub.sqlmigrationvisualizer.ui

import java.awt.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The IDE's own panel colours and fonts, turned into CSS custom properties that override the web UI's
 * brand surfaces, so the tool window reads as part of the IDE in any theme.
 *
 * The brand's text, accent and status colours stay. The IDE's panel background is adopted only when every
 * one of them keeps 4.5:1 on the surfaces derived from it; a mid-grey or tinted custom theme keeps the
 * plugin's own surfaces instead.
 */
data class IdeAppearance(
    val isDark: Boolean,
    val panelBackground: Color? = null,
    val border: Color? = null,
    val uiFontFamily: String? = null,
    val editorFontFamily: String? = null,
) {
    fun cssVariables(): Map<String, String> {
        val variables = linkedMapOf<String, String>()
        surfaceVariables()?.let(variables::putAll)
        safeFontFamily(uiFontFamily)?.let { variables["--ide-font-sans"] = "'$it'" }
        safeFontFamily(editorFontFamily)?.let { variables["--ide-font-mono"] = "'$it'" }
        return variables
    }

    private fun surfaceVariables(): Map<String, String>? {
        val ground = panelBackground?.let { Color(it.red, it.green, it.blue) } ?: return null
        val groundLuminance = luminance(ground)
        if (isDark && groundLuminance > MAX_DARK_GROUND_LUMINANCE) return null
        if (!isDark && groundLuminance < MIN_LIGHT_GROUND_LUMINANCE) return null

        val palette = if (isDark) DARK else LIGHT
        val secondary: Color
        val tertiary: Color
        val elevated: Color
        val hover: Color
        if (isDark) {
            secondary = mix(palette.textPrimary, ground, 0.04)
            tertiary = mix(palette.textPrimary, ground, 0.08)
            elevated = mix(palette.textPrimary, ground, 0.12)
            hover = mix(palette.textPrimary, ground, 0.16)
        } else {
            secondary = Color.WHITE
            // Light inputs and wells are tinted from white, not from the ground: the brand's light text
            // colours sit close to 4.5:1 and would fall under it on anything darker.
            tertiary = mix(palette.accentPrimary, Color.WHITE, 0.04)
            elevated = mix(palette.accentPrimary, Color.WHITE, 0.08)
            hover = mix(palette.accentPrimary, Color.WHITE, 0.12)
        }

        val surfaces = listOf(ground, secondary, tertiary)
        if (palette.textColors.any { text -> surfaces.any { contrast(text, it) < MIN_TEXT_CONTRAST } }) return null

        val borderColor = border?.let { Color(it.red, it.green, it.blue) } ?: mix(palette.textPrimary, ground, 0.18)
        return linkedMapOf(
            "--bg-primary" to hex(ground),
            "--bg-secondary" to hex(secondary),
            "--bg-tertiary" to hex(tertiary),
            "--bg-elevated" to hex(elevated),
            "--bg-hover" to hex(hover),
            "--border-default" to hex(borderColor),
            "--border-subtle" to hex(mix(borderColor, ground, 0.5)),
            "--text-muted" to hex(palette.textMuted),
            "--accent-primary" to hex(palette.accentPrimary),
            "--accent-primary-hover" to hex(palette.accentPrimaryHover),
        )
    }

    internal data class Palette(
        val textPrimary: Color,
        val textSecondary: Color,
        val textMuted: Color,
        val accentPrimary: Color,
        val accentPrimaryHover: Color,
        val success: Color,
        val warning: Color,
        val error: Color,
    ) {
        val textColors get() = listOf(textPrimary, textSecondary, textMuted, accentPrimary, success, warning, error)
    }

    companion object {
        const val MIN_TEXT_CONTRAST = 4.5
        private const val MAX_DARK_GROUND_LUMINANCE = 0.18
        private const val MIN_LIGHT_GROUND_LUMINANCE = 0.5

        // Text and status colours from styles.css (IdeAppearanceTest keeps them in step). On an IDE
        // ground the dark theme lifts muted text and the accent one step, since the IDE's greys are lighter
        // than the plugin's own #131821.
        internal val DARK = Palette(
            textPrimary = Color(0xEEF4FF),
            textSecondary = Color(0xC4CEE0),
            textMuted = Color(0xA3AEC2),
            accentPrimary = Color(0x9AAEFF),
            accentPrimaryHover = Color(0xB8C6FF),
            success = Color(0x78DFA8),
            warning = Color(0xF5C46B),
            error = Color(0xFF9E9E),
        )
        internal val LIGHT = Palette(
            textPrimary = Color(0x172233),
            textSecondary = Color(0x506077),
            textMuted = Color(0x5D6C82),
            accentPrimary = Color(0x3B5BDB),
            accentPrimaryHover = Color(0x2F4BC4),
            success = Color(0x0A7F50),
            warning = Color(0xA35F00),
            error = Color(0xC23030),
        )

        private val SAFE_FONT_FAMILY = Regex("[A-Za-z0-9 ._-]{1,64}")
        private val JAVA_LOGICAL_FONTS = setOf("dialog", "dialoginput", "sansserif", "serif", "monospaced")

        /** A family name safe to quote inside a CSS value and a JS string; Java's logical fonts mean nothing to Chromium. */
        internal fun safeFontFamily(family: String?): String? {
            val trimmed = family?.trim() ?: return null
            if (!SAFE_FONT_FAMILY.matches(trimmed)) return null
            if (trimmed.lowercase() in JAVA_LOGICAL_FONTS) return null
            return trimmed
        }

        internal fun hex(color: Color): String = "#%02x%02x%02x".format(color.red, color.green, color.blue)

        internal fun mix(foreground: Color, background: Color, amount: Double): Color {
            fun channel(f: Int, b: Int) = (f * amount + b * (1 - amount)).roundToInt().coerceIn(0, 255)
            return Color(
                channel(foreground.red, background.red),
                channel(foreground.green, background.green),
                channel(foreground.blue, background.blue),
            )
        }

        internal fun luminance(color: Color): Double {
            fun linear(channel: Int): Double {
                val c = channel / 255.0
                return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
        }

        internal fun contrast(a: Color, b: Color): Double {
            val la = luminance(a)
            val lb = luminance(b)
            return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
        }
    }
}
