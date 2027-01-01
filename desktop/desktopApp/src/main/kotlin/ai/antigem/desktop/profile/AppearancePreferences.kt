package ai.antigem.desktop.profile

import ai.antigem.theme.Accent
import ai.antigem.theme.EtaAppearance
import ai.antigem.theme.FontOption
import ai.antigem.theme.FontScaleDefaults
import ai.antigem.theme.GlassStrength
import ai.antigem.theme.Palette
import kotlinx.serialization.Serializable

internal object DesktopThemeMode {
    const val SYSTEM = "SYSTEM"
    const val LIGHT = "LIGHT"
    const val DARK = "DARK"
    val ALL = setOf(SYSTEM, LIGHT, DARK)
}

/**
 * Desktop appearance preferences persisted atomically in `appearance.prefs`.
 * Values mirror Android's Eta appearance, font scaling, custom font, and glass/motion settings.
 */
@Serializable
internal data class DesktopAppearancePrefs(
    val themeMode: String = DesktopThemeMode.SYSTEM,
    val monet: Boolean = false,
    val palette: String = Palette.TONAL_SPOT.name.lowercase(),
    val accent: String = Accent.SYSTEM.name.lowercase(),
    val pureBlack: Boolean = false,
    val appFontScale: Float = 1f,
    val chatFontScale: Float = 1f,
    val blurEffects: Boolean = false,
    val glassStrength: String = GlassStrength.STANDARD.name,
    val menuMotion: Boolean = true,
    val reducedMotion: Boolean = false,
    val appFont: String = FontOption.DEFAULT.name,
    val chatFont: String = FontOption.DEFAULT.name,
    val customAppFontPath: String? = null,
    val customChatFontPath: String? = null,
    val customSeedHex: String? = null,
    val autoContrast: Boolean = true,
) {
    private fun validHexOrNull(): String? {
        val raw = customSeedHex?.trim()?.removePrefix("#") ?: return null
        return if (raw.length == 6 && raw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "#${raw.uppercase()}"
        } else null
    }

    fun isValid(): Boolean =
        themeMode in DesktopThemeMode.ALL &&
            appFontScale.isFinite() && appFontScale in FontScaleDefaults.APP_MIN..FontScaleDefaults.APP_MAX &&
            chatFontScale.isFinite() && chatFontScale in FontScaleDefaults.CHAT_MIN..FontScaleDefaults.CHAT_MAX &&
            Palette.entries.any { it.name.equals(palette, ignoreCase = true) } &&
            Accent.entries.any { it.name.equals(accent, ignoreCase = true) } &&
            GlassStrength.entries.any { it.name.equals(glassStrength, ignoreCase = true) } &&
            FontOption.entries.any { it.name.equals(appFont, ignoreCase = true) } &&
            FontOption.entries.any { it.name.equals(chatFont, ignoreCase = true) } &&
            (customSeedHex == null || validHexOrNull() != null)

    fun normalized(): DesktopAppearancePrefs = copy(
        themeMode = themeMode.uppercase().takeIf { it in DesktopThemeMode.ALL } ?: DesktopThemeMode.SYSTEM,
        palette = resolvedPalette().name.lowercase(),
        accent = resolvedAccent().name.lowercase(),
        appFontScale = FontScaleDefaults.clampApp(if (appFontScale.isFinite()) appFontScale else 1f),
        chatFontScale = FontScaleDefaults.clampChat(if (chatFontScale.isFinite()) chatFontScale else 1f),
        glassStrength = resolvedStrength().name,
        appFont = resolvedAppFont().name,
        chatFont = resolvedChatFont().name,
        customSeedHex = validHexOrNull(),
    )

    fun resolvedPalette(): Palette =
        Palette.entries.firstOrNull { it.name.equals(palette, ignoreCase = true) } ?: Palette.TONAL_SPOT

    fun resolvedAccent(): Accent =
        Accent.entries.firstOrNull { it.name.equals(accent, ignoreCase = true) } ?: Accent.SYSTEM

    fun resolvedStrength(): GlassStrength =
        GlassStrength.entries.firstOrNull { it.name.equals(glassStrength, ignoreCase = true) } ?: GlassStrength.STANDARD

    fun resolvedAppFont(): FontOption =
        FontOption.entries.firstOrNull { it.name.equals(appFont, ignoreCase = true) } ?: FontOption.DEFAULT

    fun resolvedChatFont(): FontOption =
        FontOption.entries.firstOrNull { it.name.equals(chatFont, ignoreCase = true) } ?: FontOption.DEFAULT

    fun toEtaAppearance(): EtaAppearance {
        val seedArgb = validHexOrNull()?.removePrefix("#")?.toLongOrNull(16)?.let { 0xFF000000L or it }
        return EtaAppearance(
            monet = monet,
            palette = resolvedPalette(),
            accent = resolvedAccent(),
            pureBlack = pureBlack,
            customSeedArgb = seedArgb,
            autoContrast = autoContrast,
        )
    }
}
