package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class CadViewportColors(
    val isDark: Boolean,
    val canvasBackground: Color,
    val gridMinor: Color,
    val gridMajor: Color,
    val entityDefault: Color,
    val entitySelected: Color,
    val entityPreview: Color,
    val entityConstruction: Color,
    val loopSolvedFill: Color,
    val loopSolvedStroke: Color,
    val conflictError: Color,
    val dimensionText: Color,
    val snapBadge: Color,
    val sectionPlane: Color,
    val sectionEdge: Color,
    val panelGlass: Color,
    val panelBorder: Color,
    val meshBase: Color,
    val meshEdge: Color,
    val meshSelectedFace: Color,
)

val DarkCadColors = CadViewportColors(
    isDark = true,
    canvasBackground = SlateCanvas,
    gridMinor = GridMinorDark,
    gridMajor = GridMajorDark,
    entityDefault = Color(0xFFD6E4F0),
    entitySelected = PrecisionAmber,
    entityPreview = IceCyan,
    entityConstruction = Color(0xFF4F6680),
    loopSolvedFill = SolvedEmeraldFill,
    loopSolvedStroke = SolvedEmerald,
    conflictError = ConflictRed,
    dimensionText = IceCyan,
    snapBadge = PrecisionAmber,
    sectionPlane = Color(0x3338BDF8),
    sectionEdge = PrecisionAmber,
    panelGlass = Color(0xE8151C25),
    panelBorder = SlateBorder,
    meshBase = Color(0xFF5A80A3),
    meshEdge = Color(0xFF0A1017),
    meshSelectedFace = PrecisionAmber,
)

val LightCadColors = CadViewportColors(
    isDark = false,
    canvasBackground = BlueprintPaper,
    gridMinor = GridMinorLight,
    gridMajor = GridMajorLight,
    entityDefault = BlueprintNavy,
    entitySelected = BlueprintAmber,
    entityPreview = Color(0xFF0284C7),
    entityConstruction = Color(0xFF7B93AC),
    loopSolvedFill = BlueprintEmeraldFill,
    loopSolvedStroke = BlueprintEmerald,
    conflictError = BlueprintRed,
    dimensionText = BlueprintNavy,
    snapBadge = BlueprintAmber,
    sectionPlane = Color(0x280F4C81),
    sectionEdge = BlueprintAmber,
    panelGlass = Color(0xF0FFFFFF),
    panelBorder = BlueprintBorder,
    meshBase = Color(0xFF7DA3C6),
    meshEdge = Color(0xFF0E2942),
    meshSelectedFace = BlueprintAmber,
)

val LocalCadColors = staticCompositionLocalOf { DarkCadColors }

private val DarkMaterialScheme = darkColorScheme(
    primary = IceCyan,
    onPrimary = Color(0xFF042031),
    primaryContainer = IceCyanDim,
    onPrimaryContainer = Color(0xFFBFE9FF),
    secondary = PrecisionAmber,
    onSecondary = Color(0xFF2B1800),
    secondaryContainer = PrecisionAmberDim,
    onSecondaryContainer = Color(0xFFFFE0A3),
    tertiary = SolvedEmerald,
    onTertiary = Color(0xFF022B1E),
    error = ConflictRed,
    onError = Color(0xFFFFFFFF),
    errorContainer = ConflictRedDim,
    onErrorContainer = Color(0xFFFFDAD6),
    background = SlateCanvas,
    onBackground = TextPrimaryDark,
    surface = SlateSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = SlateBorder,
    outlineVariant = Color(0xFF1F2B39),
)

private val LightMaterialScheme = lightColorScheme(
    primary = BlueprintNavy,
    onPrimary = Color.White,
    primaryContainer = BlueprintNavyDim,
    onPrimaryContainer = Color(0xFF072B49),
    secondary = BlueprintAmber,
    onSecondary = Color.White,
    tertiary = BlueprintEmerald,
    onTertiary = Color.White,
    error = BlueprintRed,
    onError = Color.White,
    background = BlueprintPaper,
    onBackground = TextPrimaryLight,
    surface = BlueprintSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = BlueprintSurfaceElevated,
    onSurfaceVariant = TextSecondaryLight,
    outline = BlueprintBorder,
    outlineVariant = Color(0xFFD8E2EE),
)

private val CadShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp),
)

@Composable
fun StructDraftTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkMaterialScheme else LightMaterialScheme
    val cadColors = if (darkTheme) DarkCadColors else LightCadColors
    CompositionLocalProvider(LocalCadColors provides cadColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = CadShapes,
            content = content,
        )
    }
}
