package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.view.WindowCompat

private val QuantPulseColorScheme = darkColorScheme(
  primary = AccentIndigo,
  onPrimary = TextPrimary,
  primaryContainer = AccentIndigoSoft,
  onPrimaryContainer = AccentIndigoText,
  secondary = Ema21Cyan,
  onSecondary = SurfaceSlate0,
  tertiary = AmberSignal,
  onTertiary = SurfaceSlate0,
  tertiaryContainer = AmberSignalSoft,
  onTertiaryContainer = AmberSignal,
  background = SurfaceSlate0,
  onBackground = TextPrimary,
  surface = SurfaceSlate1,
  onSurface = TextPrimary,
  surfaceVariant = SurfaceSlate2,
  onSurfaceVariant = TextMuted,
  surfaceDim = SurfaceSlate0,
  surfaceBright = SurfaceSlate3,
  surfaceContainerLowest = SurfaceSlate0,
  surfaceContainerLow = SurfaceSlate1,
  surfaceContainer = SurfaceSlate1,
  surfaceContainerHigh = SurfaceSlate2,
  surfaceContainerHighest = SurfaceSlate3,
  inverseSurface = SurfaceSlate3,
  inverseOnSurface = TextPrimary,
  inversePrimary = AccentIndigo,
  outline = HairlineBorder,
  outlineVariant = BorderSubtle,
  error = BearishRose,
  onError = TextPrimary,
  errorContainer = BearishRoseSoft,
  onErrorContainer = BearishRose,
)

private val QuantPulseShapes = Shapes(
  extraSmall = RoundedCornerShape(8.dp),
  small = RoundedCornerShape(12.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(20.dp),
  extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun QuantPulseTheme(
  content: @Composable () -> Unit,
) {
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window
      if (window != null) {
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = false
      }
    }
  }

  MaterialTheme(
    colorScheme = QuantPulseColorScheme,
    typography = QuantPulseTypography,
    shapes = QuantPulseShapes,
    content = content,
  )
}
