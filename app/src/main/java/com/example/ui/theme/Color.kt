package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.example.model.AppTheme

@Immutable
data class NexusPalette(
    val theme: AppTheme,
    val isMonochrome: Boolean,
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val navSurface: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHighest: Color,
    val obsidianVoid: Color,
    val border: Color,
    val borderSubtle: Color,
    val divider: Color,
    val accent: Color,
    val accentBright: Color,
    val accentMuted: Color,
    val accentContainer: Color,
    val onAccent: Color,
    val secondaryAccent: Color,
    val secondaryAccentContainer: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val heroCardBorder: Color,
    val heroGlowColor: Color,
    val heroVeilTop: Color,
    val heroVeilMid: Color,
    val heroVeilBottom: Color,
    val heroProfileTitleColor: Color,
    val primaryButtonStart: Color,
    val primaryButtonEnd: Color,
    val primaryButtonText: Color,
    val primaryButtonGlow: Color,
    val activePillFill: Color,
    val activePillBorder: Color,
    val activePillText: Color,
    val activePillGlow: Color,
    val inactivePillFill: Color,
    val inactivePillBorder: Color,
    val inactivePillText: Color,
    val badgeActiveFill: Color,
    val badgeActiveBorder: Color,
    val badgeActiveText: Color,
    val badgeActiveDot: Color,
    val badgeInactiveFill: Color,
    val badgeInactiveBorder: Color,
    val badgeInactiveText: Color,
    val badgeInactiveDot: Color,
    val badgeSecondaryFill: Color,
    val badgeSecondaryBorder: Color,
    val badgeSecondaryText: Color,
    val badgeSecondaryDot: Color,
    val iconBoxFill: Color,
    val iconBoxBorder: Color,
    val iconBoxTint: Color,
    val headerLogoBg: Color,
    val headerLogoBorder: Color,
    val switchCheckedThumb: Color,
    val switchCheckedTrack: Color,
    val switchCheckedBorder: Color,
    val switchUncheckedThumb: Color,
    val switchUncheckedTrack: Color,
    val sliderThumb: Color,
    val sliderActiveTrack: Color,
    val sliderInactiveTrack: Color,
    val navSelectedFill: Color,
    val navIndicatorColor: Color,
    val navActiveTint: Color,
    val statusEmerald: Color,
    val statusAmber: Color,
    val statusCrimson: Color,
    val editToolbarBg: Color,
    val defaultControlFill: Color,
    val defaultControlStroke: Color
)

val MonochromeNexusPalette = NexusPalette(
    theme = AppTheme.MONOCHROME,
    isMonochrome = true,
    backgroundTop = Color(0xFF121212),
    backgroundBottom = Color(0xFF161616),
    navSurface = Color(0xFF141414),
    surface = Color(0xFF1D1D1D),
    surfaceElevated = Color(0xFF242424),
    surfaceHighest = Color(0xFF2C2C2E),
    obsidianVoid = Color(0xFF101010),
    border = Color(0xFF2E2E2E),
    borderSubtle = Color(0x21FFFFFF),
    divider = Color(0x1AFFFFFF),
    accent = Color(0xFFFFFFFF),
    accentBright = Color(0xFFE5E5EA),
    accentMuted = Color(0xFF7A7A7A),
    accentContainer = Color(0xFF2B2B2E),
    onAccent = Color(0xFF121212),
    secondaryAccent = Color(0xFFB4B4BA),
    secondaryAccentContainer = Color(0xFF262629),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9A9AA0),
    textMuted = Color(0xFF76767C),
    heroCardBorder = Color(0x21FFFFFF),
    heroGlowColor = Color(0x00FFFFFF),
    heroVeilTop = Color(0x4D121212),
    heroVeilMid = Color(0xB818181A),
    heroVeilBottom = Color(0xEB1D1D1D),
    heroProfileTitleColor = Color(0xFFFFFFFF),
    primaryButtonStart = Color(0xFFFFFFFF),
    primaryButtonEnd = Color(0xFFFFFFFF),
    primaryButtonText = Color(0xFF121212),
    primaryButtonGlow = Color(0x00FFFFFF),
    activePillFill = Color(0xFF3E3E42),
    activePillBorder = Color(0x70FFFFFF),
    activePillText = Color(0xFFFFFFFF),
    activePillGlow = Color(0x73FFFFFF),
    inactivePillFill = Color(0x0DFFFFFF),
    inactivePillBorder = Color(0xFF2E2E2E),
    inactivePillText = Color(0xFF9A9AA0),
    badgeActiveFill = Color(0xFF2E2E32),
    badgeActiveBorder = Color(0x4DFFFFFF),
    badgeActiveText = Color(0xFFFFFFFF),
    badgeActiveDot = Color(0xFFFFFFFF),
    badgeInactiveFill = Color(0xFF1A1A1C),
    badgeInactiveBorder = Color(0xFF2E2E2E),
    badgeInactiveText = Color(0xFF9A9AA0),
    badgeInactiveDot = Color(0xFF7A7A7A),
    badgeSecondaryFill = Color(0xFF2E2E32),
    badgeSecondaryBorder = Color(0x4DFFFFFF),
    badgeSecondaryText = Color(0xFFFFFFFF),
    badgeSecondaryDot = Color(0xFFFFFFFF),
    iconBoxFill = Color(0xFF242424),
    iconBoxBorder = Color(0xFF2E2E2E),
    iconBoxTint = Color(0xFFFFFFFF),
    headerLogoBg = Color(0xFF242424),
    headerLogoBorder = Color(0x21FFFFFF),
    switchCheckedThumb = Color(0xFFFFFFFF),
    switchCheckedTrack = Color(0xFF7A7A7A),
    switchCheckedBorder = Color(0x59FFFFFF),
    switchUncheckedThumb = Color(0xFF9E9E9E),
    switchUncheckedTrack = Color(0xFF242424),
    sliderThumb = Color(0xFFE5E5EA),
    sliderActiveTrack = Color(0xFF9E9E9E),
    sliderInactiveTrack = Color(0xFF2E2E2E),
    navSelectedFill = Color(0xFF28282B),
    navIndicatorColor = Color(0xFFFFFFFF),
    navActiveTint = Color(0xFFFFFFFF),
    statusEmerald = Color(0xFFE5E5EA),
    statusAmber = Color(0xFF9E9E9E),
    statusCrimson = Color(0xFFD4D4D8),
    editToolbarBg = Color(0xED161616),
    defaultControlFill = Color(0x66161616),
    defaultControlStroke = Color(0xCCFFFFFF)
)

val NeonGreenNexusPalette = NexusPalette(
    theme = AppTheme.NEON_GREEN,
    isMonochrome = false,
    backgroundTop = Color(0xFF08100B),
    backgroundBottom = Color(0xFF0B140E),
    navSurface = Color(0xFF0A120D),
    surface = Color(0xFF101B14),
    surfaceElevated = Color(0xFF16251C),
    surfaceHighest = Color(0xFF1E3226),
    obsidianVoid = Color(0xFF070E0A),
    border = Color(0xFF1E3A28),
    borderSubtle = Color(0x4D26E874),
    divider = Color(0x2426E874),
    accent = Color(0xFF28EE78),
    accentBright = Color(0xFF56FF9A),
    accentMuted = Color(0xFF199C4E),
    accentContainer = Color(0xFF142E1F),
    onAccent = Color(0xFF05180C),
    secondaryAccent = Color(0xFF2AE87B),
    secondaryAccentContainer = Color(0xFF132A1D),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF91AA99),
    textMuted = Color(0xFF637B6B),
    heroCardBorder = Color(0x4D26E874),
    heroGlowColor = Color(0x661AE066),
    heroVeilTop = Color(0x4D09120D),
    heroVeilMid = Color(0xAD0D1811),
    heroVeilBottom = Color(0xEB101B14),
    heroProfileTitleColor = Color(0xFFFFFFFF),
    primaryButtonStart = Color(0xFF39FF88),
    primaryButtonEnd = Color(0xFF0CE060),
    primaryButtonText = Color(0xFF04170B),
    primaryButtonGlow = Color(0x8C24F276),
    activePillFill = Color(0xFF132D1E),
    activePillBorder = Color(0xB828EE78),
    activePillText = Color(0xFF3BF587),
    activePillGlow = Color(0x7028EE78),
    inactivePillFill = Color(0x141F3A2A),
    inactivePillBorder = Color(0xFF1E3A28),
    inactivePillText = Color(0xFF91AA99),
    badgeActiveFill = Color(0xFF142E1F),
    badgeActiveBorder = Color(0xB328EE78),
    badgeActiveText = Color(0xFF42F58B),
    badgeActiveDot = Color(0xFF38FF88),
    badgeInactiveFill = Color(0xFF122319),
    badgeInactiveBorder = Color(0x6E22B85E),
    badgeInactiveText = Color(0xFF8FB89D),
    badgeInactiveDot = Color(0xFF26C967),
    badgeSecondaryFill = Color(0xFF142E1F),
    badgeSecondaryBorder = Color(0xB328EE78),
    badgeSecondaryText = Color(0xFF42F58B),
    badgeSecondaryDot = Color(0xFF38FF88),
    iconBoxFill = Color(0xFF172B1E),
    iconBoxBorder = Color(0x4D28EE78),
    iconBoxTint = Color(0xFF34F080),
    headerLogoBg = Color(0xFF12261A),
    headerLogoBorder = Color(0x9928EE78),
    switchCheckedThumb = Color(0xFFFFFFFF),
    switchCheckedTrack = Color(0xFF1AD666),
    switchCheckedBorder = Color(0xFF46FF92),
    switchUncheckedThumb = Color(0xFF7FA38B),
    switchUncheckedTrack = Color(0xFF16251C),
    sliderThumb = Color(0xFF2AF07B),
    sliderActiveTrack = Color(0xFF22DC6D),
    sliderInactiveTrack = Color(0xFF1A2F22),
    navSelectedFill = Color(0xFF162B1E),
    navIndicatorColor = Color(0xFF28EE78),
    navActiveTint = Color(0xFF34F080),
    statusEmerald = Color(0xFF42F58B),
    statusAmber = Color(0xFF7AD99E),
    statusCrimson = Color(0xFFFF7A7A),
    editToolbarBg = Color(0xED0B150E),
    defaultControlFill = Color(0x660B150E),
    defaultControlStroke = Color(0xCC34F080)
)

val CrimsonOrangeNexusPalette = NexusPalette(
    theme = AppTheme.CRIMSON_ORANGE,
    isMonochrome = false,
    backgroundTop = Color(0xFF120808),
    backgroundBottom = Color(0xFF170B09),
    navSurface = Color(0xFF140908),
    surface = Color(0xFF1D1110),
    surfaceElevated = Color(0xFF291614),
    surfaceHighest = Color(0xFF361D1A),
    obsidianVoid = Color(0xFF0F0707),
    border = Color(0xFF46221D),
    borderSubtle = Color(0x52FF4D3E),
    divider = Color(0x26FF5238),
    accent = Color(0xFFFF4652),
    accentBright = Color(0xFFFF7052),
    accentMuted = Color(0xFFB53139),
    accentContainer = Color(0xFF2E1416),
    onAccent = Color(0xFF1A0505),
    secondaryAccent = Color(0xFFFF9828),
    secondaryAccentContainer = Color(0xFF2E1A0D),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFB39895),
    textMuted = Color(0xFF7E6663),
    heroCardBorder = Color(0x52FF4838),
    heroGlowColor = Color(0x6BE63426),
    heroVeilTop = Color(0x4D140808),
    heroVeilMid = Color(0xAD190B0A),
    heroVeilBottom = Color(0xEB1D1110),
    heroProfileTitleColor = Color(0xFFFFFFFF),
    primaryButtonStart = Color(0xFFFF365C),
    primaryButtonEnd = Color(0xFFFF6E1A),
    primaryButtonText = Color(0xFF1A0505),
    primaryButtonGlow = Color(0x94FF5038),
    activePillFill = Color(0xFF2E1214),
    activePillBorder = Color(0xC2FF4250),
    activePillText = Color(0xFFFF5A64),
    activePillGlow = Color(0x75FF444E),
    inactivePillFill = Color(0x14331816),
    inactivePillBorder = Color(0xFF46221D),
    inactivePillText = Color(0xFFB39895),
    badgeActiveFill = Color(0xFF301316),
    badgeActiveBorder = Color(0xB8FF4250),
    badgeActiveText = Color(0xFFFF6B73),
    badgeActiveDot = Color(0xFFFF525C),
    badgeInactiveFill = Color(0xFF291214),
    badgeInactiveBorder = Color(0x8CFF3E4D),
    badgeInactiveText = Color(0xFFC99B9D),
    badgeInactiveDot = Color(0xFFFF4D58),
    badgeSecondaryFill = Color(0xFF2E1A0D),
    badgeSecondaryBorder = Color(0xCCFF9824),
    badgeSecondaryText = Color(0xFFFFA83E),
    badgeSecondaryDot = Color(0xFFFFA02E),
    iconBoxFill = Color(0xFF2C1514),
    iconBoxBorder = Color(0x4DFF4652),
    iconBoxTint = Color(0xFFFF4E58),
    headerLogoBg = Color(0xFF2A1212),
    headerLogoBorder = Color(0x99FF5238),
    switchCheckedThumb = Color(0xFFFFFFFF),
    switchCheckedTrack = Color(0xFFE63946),
    switchCheckedBorder = Color(0xFFFF665C),
    switchUncheckedThumb = Color(0xFFA68885),
    switchUncheckedTrack = Color(0xFF291614),
    sliderThumb = Color(0xFFFF4B56),
    sliderActiveTrack = Color(0xFFFF3E4D),
    sliderInactiveTrack = Color(0xFF361D1A),
    navSelectedFill = Color(0xFF2D1514),
    navIndicatorColor = Color(0xFFFF4652),
    navActiveTint = Color(0xFFFF525C),
    statusEmerald = Color(0xFFFFA83E),
    statusAmber = Color(0xFFFF7D3B),
    statusCrimson = Color(0xFFFF5A64),
    editToolbarBg = Color(0xED140A09),
    defaultControlFill = Color(0x66140A09),
    defaultControlStroke = Color(0xCCFF5A64)
)

val CyberPurpleNexusPalette = NexusPalette(
    theme = AppTheme.CYBER_PURPLE,
    isMonochrome = false,
    backgroundTop = Color(0xFF0C0714),
    backgroundBottom = Color(0xFF110A1C),
    navSurface = Color(0xFF0E0817),
    surface = Color(0xFF170F23),
    surfaceElevated = Color(0xFF211632),
    surfaceHighest = Color(0xFF2C1E42),
    obsidianVoid = Color(0xFF090510),
    border = Color(0xFF382454),
    borderSubtle = Color(0x5CC864FF),
    divider = Color(0x24BA5CFF),
    accent = Color(0xFFD052FF),
    accentBright = Color(0xFFE282FF),
    accentMuted = Color(0xFF8C3BB8),
    accentContainer = Color(0xFF26153C),
    onAccent = Color(0xFF14051C),
    secondaryAccent = Color(0xFFC074FF),
    secondaryAccentContainer = Color(0xFF241438),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFA797BC),
    textMuted = Color(0xFF74658A),
    heroCardBorder = Color(0x54B254FF),
    heroGlowColor = Color(0x708E24E6),
    heroVeilTop = Color(0x4D0D0716),
    heroVeilMid = Color(0xAD120A1E),
    heroVeilBottom = Color(0xEB170F23),
    heroProfileTitleColor = Color(0xFFD87BFF),
    primaryButtonStart = Color(0xFFE05CFF),
    primaryButtonEnd = Color(0xFFBD34FF),
    primaryButtonText = Color(0xFF14051C),
    primaryButtonGlow = Color(0x94D248FF),
    activePillFill = Color(0xFF25143B),
    activePillBorder = Color(0xC2A452FF),
    activePillText = Color(0xFFD688FF),
    activePillGlow = Color(0x73B65CFF),
    inactivePillFill = Color(0x1426163C),
    inactivePillBorder = Color(0xFF382454),
    inactivePillText = Color(0xFFA797BC),
    badgeActiveFill = Color(0xFF281640),
    badgeActiveBorder = Color(0xB8A85EFF),
    badgeActiveText = Color(0xFFDCA1FF),
    badgeActiveDot = Color(0xFFD48BFF),
    badgeInactiveFill = Color(0xFF221336),
    badgeInactiveBorder = Color(0x808F4DFF),
    badgeInactiveText = Color(0xFFB7A3CE),
    badgeInactiveDot = Color(0xFFB97BFF),
    badgeSecondaryFill = Color(0xFF281640),
    badgeSecondaryBorder = Color(0xB8A85EFF),
    badgeSecondaryText = Color(0xFFDCA1FF),
    badgeSecondaryDot = Color(0xFFD48BFF),
    iconBoxFill = Color(0xFF241638),
    iconBoxBorder = Color(0x4DB85CFF),
    iconBoxTint = Color(0xFFC875FF),
    headerLogoBg = Color(0xFF25153B),
    headerLogoBorder = Color(0x99B65CFF),
    switchCheckedThumb = Color(0xFFFFFFFF),
    switchCheckedTrack = Color(0xFFA044FF),
    switchCheckedBorder = Color(0xFFD078FF),
    switchUncheckedThumb = Color(0xFF9684B0),
    switchUncheckedTrack = Color(0xFF211632),
    sliderThumb = Color(0xFFD468FF),
    sliderActiveTrack = Color(0xFFC452FF),
    sliderInactiveTrack = Color(0xFF2A1D3D),
    navSelectedFill = Color(0xFF231538),
    navIndicatorColor = Color(0xFFD052FF),
    navActiveTint = Color(0xFFD682FF),
    statusEmerald = Color(0xFFDCA1FF),
    statusAmber = Color(0xFFB97BFF),
    statusCrimson = Color(0xFFFF6B9E),
    editToolbarBg = Color(0xED0E0817),
    defaultControlFill = Color(0x660E0817),
    defaultControlStroke = Color(0xCCD682FF)
)

val ArcticCyanNexusPalette = NexusPalette(
    theme = AppTheme.ARCTIC_CYAN,
    isMonochrome = false,
    backgroundTop = Color(0xFF071017),
    backgroundBottom = Color(0xFF0A161F),
    navSurface = Color(0xFF08131B),
    surface = Color(0xFF0E1B24),
    surfaceElevated = Color(0xFF142633),
    surfaceHighest = Color(0xFF1C3242),
    obsidianVoid = Color(0xFF050C12),
    border = Color(0xFF1C3A4E),
    borderSubtle = Color(0x591CE0FF),
    divider = Color(0x241AD4FF),
    accent = Color(0xFF1CE2FF),
    accentBright = Color(0xFF5AEBFF),
    accentMuted = Color(0xFF0E8EAA),
    accentContainer = Color(0xFF112D3E),
    onAccent = Color(0xFF03141E),
    secondaryAccent = Color(0xFF38C8FF),
    secondaryAccentContainer = Color(0xFF102838),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF8FA8B8),
    textMuted = Color(0xFF5E788A),
    heroCardBorder = Color(0x521CE0FF),
    heroGlowColor = Color(0x6600A6E6),
    heroVeilTop = Color(0x4D081219),
    heroVeilMid = Color(0xAD0B1720),
    heroVeilBottom = Color(0xEB0E1B24),
    heroProfileTitleColor = Color(0xFF28E2FF),
    primaryButtonStart = Color(0xFF28ECFF),
    primaryButtonEnd = Color(0xFF00A2FF),
    primaryButtonText = Color(0xFF03141E),
    primaryButtonGlow = Color(0x8C14C8FF),
    activePillFill = Color(0xFF102A3A),
    activePillBorder = Color(0xBA1CE0FF),
    activePillText = Color(0xFF3CE8FF),
    activePillGlow = Color(0x701CE0FF),
    inactivePillFill = Color(0x14163040),
    inactivePillBorder = Color(0xFF1C3A4E),
    inactivePillText = Color(0xFF8FA8B8),
    badgeActiveFill = Color(0xFF112F40),
    badgeActiveBorder = Color(0xBA1CE0FF),
    badgeActiveText = Color(0xFF5CEBFF),
    badgeActiveDot = Color(0xFF42EAFF),
    badgeInactiveFill = Color(0xFF102431),
    badgeInactiveBorder = Color(0x7A16A8CC),
    badgeInactiveText = Color(0xFF93B7C7),
    badgeInactiveDot = Color(0xFF28C8E8),
    badgeSecondaryFill = Color(0xFF112F40),
    badgeSecondaryBorder = Color(0xBA1CE0FF),
    badgeSecondaryText = Color(0xFF5CEBFF),
    badgeSecondaryDot = Color(0xFF42EAFF),
    iconBoxFill = Color(0xFF142836),
    iconBoxBorder = Color(0x4D1CE0FF),
    iconBoxTint = Color(0xFF34E2FF),
    headerLogoBg = Color(0xFF112938),
    headerLogoBorder = Color(0x991CE0FF),
    switchCheckedThumb = Color(0xFFFFFFFF),
    switchCheckedTrack = Color(0xFF0FB8E6),
    switchCheckedBorder = Color(0xFF46EAFF),
    switchUncheckedThumb = Color(0xFF7D9DB0),
    switchUncheckedTrack = Color(0xFF142633),
    sliderThumb = Color(0xFF24E4FF),
    sliderActiveTrack = Color(0xFF18D0F5),
    sliderInactiveTrack = Color(0xFF182C3A),
    navSelectedFill = Color(0xFF122736),
    navIndicatorColor = Color(0xFF1CE2FF),
    navActiveTint = Color(0xFF34E2FF),
    statusEmerald = Color(0xFF5CEBFF),
    statusAmber = Color(0xFF66C8FF),
    statusCrimson = Color(0xFFFF7A85),
    editToolbarBg = Color(0xED08131B),
    defaultControlFill = Color(0x6608131B),
    defaultControlStroke = Color(0xCC34E2FF)
)

fun paletteForTheme(theme: AppTheme): NexusPalette = when (theme) {
    AppTheme.MONOCHROME -> MonochromeNexusPalette
    AppTheme.NEON_GREEN -> NeonGreenNexusPalette
    AppTheme.CRIMSON_ORANGE -> CrimsonOrangeNexusPalette
    AppTheme.CYBER_PURPLE -> CyberPurpleNexusPalette
    AppTheme.ARCTIC_CYAN -> ArcticCyanNexusPalette
}

val LocalNexusPalette = staticCompositionLocalOf { MonochromeNexusPalette }

object NexusTheme {
    val colors: NexusPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalNexusPalette.current
}

// Reactive Compose Color Tokens (resolved dynamically from LocalNexusPalette)
val MonoBackgroundTop: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.backgroundTop
val MonoBackgroundBottom: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.backgroundBottom
val MonoNavSurface: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.navSurface
val MonoSurface: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surface
val MonoSurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surfaceElevated
val MonoSurfaceHighest: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surfaceHighest
val MonoBorder: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.border
val MonoBorderSubtle: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.borderSubtle
val MonoDivider: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.divider

val MonoWhite: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.textPrimary
val MonoOffWhite: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accentBright
val MonoSilverBright: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.secondaryAccent
val MonoSilver: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accent
val MonoSilverMuted: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accentMuted
val MonoActivePillFill: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.activePillFill
val MonoActivePillBorder: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.activePillBorder

val MonoBackgroundBrush: Brush
    @Composable
    @ReadOnlyComposable
    get() = Brush.verticalGradient(
        colors = listOf(
            LocalNexusPalette.current.backgroundTop,
            LocalNexusPalette.current.backgroundBottom
        )
    )

// Semantic Surface Tokens
val ObsidianVoid: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.obsidianVoid
val ObsidianBase: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.backgroundTop
val ObsidianSurface: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surface
val ObsidianSurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surfaceElevated
val ObsidianSurfaceHighest: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surfaceHighest
val ObsidianBorder: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.border

// Active & Secondary Accents
val MintCyan: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accent
val MintCyanDim: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accentBright
val MintCyanContainer: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accentContainer
val OnMintCyan: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.onAccent

val TacticalAzure: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.secondaryAccent
val TacticalAzureContainer: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.secondaryAccentContainer
val OnTacticalAzure: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.onAccent

// Status & Semantic Tokens
val StatusEmerald: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.statusEmerald
val StatusEmeraldContainer: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accentContainer
val StatusAmber: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.statusAmber
val StatusAmberContainer: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.secondaryAccentContainer
val StatusCrimson: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.statusCrimson
val StatusCrimsonContainer: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.surfaceElevated

// Text Hierarchy
val TextPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.textPrimary
val TextSecondary: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.textSecondary
val TextMuted: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.textMuted

// Overlay Defaults
val DefaultControlFill: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.defaultControlFill
val DefaultControlStroke: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.defaultControlStroke
val EditModeHighlight: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.accent
val EditToolbarBg: Color
    @Composable @ReadOnlyComposable get() = LocalNexusPalette.current.editToolbarBg
