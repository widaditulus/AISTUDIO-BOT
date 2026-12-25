package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.UiDensityMode

/**
 * Shared Material 3 design tokens for the dark fintech look.
 *
 * Spacing and radius scale with [LocalUiDensityMode] so COMPACT keeps more
 * content on screen while COMFORTABLE grows touch targets and breathing room.
 * Number styles always keep the original font size in both modes.
 */

const val TabularFigures = "tnum"

fun TextStyle.withTabularFigures(): TextStyle = copy(fontFeatureSettings = TabularFigures)

/** Semantic color tokens layered on top of the base palette in Color.kt. */
object QuantColors {
  val background: Color = SurfaceSlate0
  val surfaceLevel1: Color = SurfaceSlate1
  val surfaceLevel2: Color = SurfaceSlate2
  val surfaceLevel3: Color = SurfaceSlate3
  val hairline: Color = HairlineBorder

  val profit: Color = BullishEmerald
  val profitSoft: Color = BullishEmeraldSoft
  val loss: Color = BearishRose
  val lossSoft: Color = BearishRoseSoft
  val warning: Color = AmberSignal
  val warningSoft: Color = AmberSignalSoft
  val focus: Color = AccentIndigo
  val focusSoft: Color = AccentIndigoSoft
}

/** Spacing scale on a 4dp grid. */
object QuantSpacing {
  val xs: Dp = 4.dp
  val sm: Dp = 8.dp
  val md: Dp = 12.dp
  val lg: Dp = 16.dp
  val xl: Dp = 24.dp
  val xxl: Dp = 32.dp
}

/** Corner radius scale shared by cards, chips, inset groups and sheets. */
object QuantRadius {
  val chip: Dp = 10.dp
  val pill: Dp = 50.dp

  @Composable
  @ReadOnlyComposable
  fun card(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 14.dp else 16.dp

  @Composable
  @ReadOnlyComposable
  fun inset(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 10.dp else 12.dp

  @Composable
  @ReadOnlyComposable
  fun sheet(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 20.dp else 24.dp
}

/** Density-aware measurements used by cards and control rows. */
object QuantDimens {
  @Composable
  @ReadOnlyComposable
  fun cardPadding(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 10.dp else 14.dp

  @Composable
  @ReadOnlyComposable
  fun insetPadding(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 8.dp else 12.dp

  @Composable
  @ReadOnlyComposable
  fun sectionGap(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 8.dp else 12.dp

  @Composable
  @ReadOnlyComposable
  fun rowGap(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 6.dp else 8.dp

  @Composable
  @ReadOnlyComposable
  fun touchTarget(): Dp = if (LocalUiDensityMode.current == UiDensityMode.COMPACT) 44.dp else 48.dp
}

/** Tabular-figure number styles: same font size in COMPACT and COMFORTABLE. */
val QuantHeroNumberStyle = TextStyle(
  fontFamily = JetBrainsMonoFontFamily,
  fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
  fontSize = 26.sp,
  lineHeight = 32.sp,
  letterSpacing = (-0.6).sp,
  fontFeatureSettings = TabularFigures,
)

val QuantMetricNumberStyle = MonoTabularStyle.copy(
  fontSize = 13.sp,
  fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
)

val QuantCaptionNumberStyle = MonoTabularStyle.copy(
  fontSize = 11.sp,
  fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
)

@Composable
@ReadOnlyComposable
fun quantCardShape(): RoundedCornerShape = RoundedCornerShape(QuantRadius.card())

@Composable
@ReadOnlyComposable
fun quantInsetShape(): RoundedCornerShape = RoundedCornerShape(QuantRadius.inset())

@Composable
@ReadOnlyComposable
fun quantSheetShape(): RoundedCornerShape = RoundedCornerShape(QuantRadius.sheet())
