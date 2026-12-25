package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary

private const val REGISTERED_INLINE_ID = "registered_symbol_badge"

@Composable
fun rememberRegisteredBlinkProgress(): Float {
  val transition = rememberInfiniteTransition(label = "registered_mark_blink")
  val progress by transition.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 620, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "registered_mark_blink_progress",
  )
  return progress
}

@Composable
fun RegisteredText(
  text: String,
  modifier: Modifier = Modifier,
  color: Color = Color.Unspecified,
  style: TextStyle = LocalTextStyle.current,
  maxLines: Int = Int.MAX_VALUE,
  overflow: TextOverflow = TextOverflow.Clip,
  softWrap: Boolean = true,
  textAlign: TextAlign? = null,
  highlightColor: Color = AmberSignal,
) {
  if (!text.contains('®')) {
    Text(
      text = text,
      modifier = modifier,
      color = color,
      style = style,
      maxLines = maxLines,
      overflow = overflow,
      softWrap = softWrap,
      textAlign = textAlign,
    )
    return
  }

  val resolvedTextColor = when {
    color != Color.Unspecified -> color
    style.color != Color.Unspecified -> style.color
    else -> LocalContentColor.current
  }
  val isOnBrightSurface = resolvedTextColor != Color.Unspecified && resolvedTextColor.luminance() < 0.25f
  val resolvedFontSize = when {
    style.fontSize.isSpecified -> style.fontSize
    LocalTextStyle.current.fontSize.isSpecified -> LocalTextStyle.current.fontSize
    else -> 14.sp
  }
  val markColor = if (isOnBrightSurface) ObsidianBg.copy(alpha = 0.72f) else highlightColor.copy(alpha = 0.9f)

  val annotatedText = remember(text, markColor, resolvedFontSize) {
    buildAnnotatedString {
      text.forEach { ch ->
        if (ch == '®') {
          pushStyle(
            androidx.compose.ui.text.SpanStyle(
              color = markColor,
              fontSize = (resolvedFontSize.value * 0.78f).sp,
              fontWeight = FontWeight.SemiBold,
              baselineShift = androidx.compose.ui.text.style.BaselineShift.Superscript,
            ),
          )
          append("®")
          pop()
        } else {
          append(ch)
        }
      }
    }
  }

  Text(
    text = annotatedText,
    modifier = modifier,
    color = color,
    style = style,
    maxLines = maxLines,
    overflow = overflow,
    softWrap = softWrap,
    textAlign = textAlign,
  )
}
