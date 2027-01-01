package ai.antigem.ui.settings

import ai.antigem.ui.settings.components.*
import ai.antigem.i18n.L
import ai.antigem.theme.Accent
import ai.antigem.theme.Palette
import ai.antigem.theme.ThemeManager
import ai.antigem.theme.label
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchDependency
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class CustomThemeSwatch(val label: String, val argb: Long, val hex: String)

private val CUSTOM_THEME_SWATCHES = listOf(
    CustomThemeSwatch("Openagent Blue", 0xFF2563EBL, "#2563EB"),
    CustomThemeSwatch("Emerald", 0xFF10B981L, "#10B981"),
    CustomThemeSwatch("Sunset Coral", 0xFFF97316L, "#F97316"),
    CustomThemeSwatch("Midnight Indigo", 0xFF4F46E5L, "#4F46E5"),
    CustomThemeSwatch("Sakura Rose", 0xFFEC4899L, "#EC4899"),
    CustomThemeSwatch("Cyber Amber", 0xFFD97706L, "#D97706"),
    CustomThemeSwatch("Ocean Cyan", 0xFF06B6D4L, "#06B6D4"),
    CustomThemeSwatch("Obsidian Slate", 0xFF475569L, "#475569")
)

private fun parseCustomHexArgb(raw: String): Long? {
    val clean = raw.trim().removePrefix("#")
    if (clean.length != 6 || !clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return 0xFF000000L or rgb
}

private fun formatSeedHex(argb: Long?): String =
    argb?.let { "#%06X".format(it and 0xFFFFFFL) } ?: "#2563EB"

/** Shared by Theme & colors and the drawer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeGallery(cardBg: Color) {
    val state = ThemeManager.appearance
    var hexInput by remember(state.customSeedArgb) { mutableStateOf(formatSeedHex(state.customSeedArgb)) }
    val validHexArgb = parseCustomHexArgb(hexInput)
    Surface(shape = RoundedCornerShape(if (inSettingsPage()) SettingsCorner else 18.dp), color = cardBg) {
        Column(Modifier.fillMaxWidth()) {
            // A search for a hidden choice leads to the switch that reveals it.
            searchDependency(!state.monet, "settings.eta.monet", L.settings.eta.monet) {
                it in setOf("settings.eta.palette", "settings.eta.accent", "settings.eta.black")
            }
            SearchableSetting(SettingsSection.THEMES, L.settings.eta.monet, hint = L.settings.eta.monetHint, keywords = "dynamic colors material you") {
                SettingsSwitch(L.settings.eta.monet, state.monet,
                        { ThemeManager.update(state.copy(monet = it)) }, hint = L.settings.eta.monetHint)
            }
            if (state.monet) {
                if (inSettingsPage()) SettingsRule()
                SearchableSetting(SettingsSection.THEMES, L.settings.eta.palette, keywords = "monet tonal spot monochrome cmf") {
                    SettingsChoice(L.settings.eta.palette, state.palette, Palette.entries.map { it to it.label }) {
                        ThemeManager.update(state.copy(palette = it))
                    }
                }
                if (inSettingsPage()) SettingsRule()
                SearchableSetting(SettingsSection.THEMES, L.settings.eta.accent, keywords = "monet seed color") {
                    SettingsChoice(L.settings.eta.accent, state.accent, Accent.entries.map { it to it.label }) {
                        ThemeManager.update(state.copy(accent = it, customSeedArgb = null))
                    }
                }
                if (inSettingsPage()) SettingsRule()
                SearchableSetting(SettingsSection.THEMES, L.settings.eta.black, keywords = "monet amoled oled") {
                    SettingsSwitch(L.settings.eta.black, state.pureBlack,
                        { ThemeManager.update(state.copy(pureBlack = it)) })
                }
            }
            if (inSettingsPage()) SettingsRule()
            SearchableSetting(SettingsSection.THEMES, L.settings.eta.colors, hint = L.settings.eta.monetHint, keywords = "custom theme hex color seed adaptive auto contrast") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Custom User Theme", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Select a theme swatch or enter any #RRGGBB hex color. Openagent automatically adapts Light/Dark surfaces and text contrast.",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CUSTOM_THEME_SWATCHES.forEach { swatch ->
                            val selected = state.monet && state.customSeedArgb == swatch.argb
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color(swatch.argb.toInt()))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.onSurface else Color.White.copy(alpha = 0.35f),
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        hexInput = swatch.hex
                                        ThemeManager.update(state.copy(monet = true, customSeedArgb = swatch.argb))
                                    }
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = hexInput,
                            onValueChange = { hexInput = it.take(7) },
                            label = { Text("Custom Hex (#RRGGBB)") },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = validHexArgb != null,
                            onClick = {
                                validHexArgb?.let { argb ->
                                    ThemeManager.update(state.copy(monet = true, customSeedArgb = argb))
                                }
                            }
                        ) { Text("Apply") }
                    }
                    if (state.customSeedArgb != null) {
                        TextButton(
                            onClick = { ThemeManager.update(state.copy(customSeedArgb = null)) },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Reset Custom Hex (use ${state.accent.label})", fontSize = 12.sp)
                        }
                    }
                }
            }
            if (inSettingsPage()) SettingsRule()
            SettingsSwitch(
                "Auto-adjust theme & contrast",
                state.autoContrast,
                { ThemeManager.update(state.copy(autoContrast = it)) },
                hint = "Automatically harmonizes text, containers, and code readability across Light & Dark modes"
            )
        }
    }
}
