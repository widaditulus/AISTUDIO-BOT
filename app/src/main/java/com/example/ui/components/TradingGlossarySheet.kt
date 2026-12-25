package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GlossaryCategory
import com.example.model.GlossaryEntry
import com.example.model.TradingGlossary
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.Ema21CyanSoft
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TradingGlossarySheet(
  initialQuery: String = "",
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
  var selectedCategory by rememberSaveable { mutableStateOf(GlossaryCategory.ALL) }
  val filtered = remember(query, selectedCategory) {
    TradingGlossary.filter(query, selectedCategory)
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = ObsidianBg,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 20.dp)
        .testTag("trading_glossary_sheet"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = "Glosarium Trading",
            tint = Ema21Cyan,
            modifier = Modifier.size(22.dp),
          )
          Column {
            Text(
              text = "Glosarium Trading QuantPulse",
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
            Text(
              text = "${filtered.size} dari ${TradingGlossary.entries.size} istilah · Bahasa Indonesia sederhana",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.testTag("glossary_close_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Tutup Glosarium",
            tint = TextSecondary,
          )
        }
      }

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("Cari istilah: ATR, R:R, BEP, FVG, Breakout...", color = TextMuted) },
        leadingIcon = {
          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = Ema21Cyan,
          )
        },
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(onClick = { query = "" }) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Bersihkan pencarian",
                tint = TextMuted,
              )
            }
          }
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Ema21Cyan,
          unfocusedBorderColor = BorderSubtle,
          focusedContainerColor = CardSurface,
          unfocusedContainerColor = CardSurface,
          focusedTextColor = TextPrimary,
          unfocusedTextColor = TextPrimary,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("glossary_search_input"),
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        GlossaryCategory.entries.forEach { cat ->
          val selected = cat == selectedCategory
          FilterChip(
            selected = selected,
            onClick = { selectedCategory = cat },
            label = {
              Text(
                text = cat.labelId,
                style = MaterialTheme.typography.labelSmall.copy(
                  fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                maxLines = 1,
                softWrap = false,
              )
            },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = Ema21CyanSoft,
              selectedLabelColor = Ema21Cyan,
              containerColor = CardSurface,
              labelColor = TextSecondary,
            ),
            border = FilterChipDefaults.filterChipBorder(
              enabled = true,
              selected = selected,
              borderColor = BorderSubtle,
              selectedBorderColor = Ema21Cyan.copy(alpha = 0.7f),
            ),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("glossary_cat_${cat.name.lowercase()}"),
          )
        }
      }

      if (filtered.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
            .padding(20.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Istilah \"$query\" belum ditemukan. Coba kata kunci seperti ATR, BEP, R:R, FVG, atau Breakout.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 480.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(filtered, key = { it.id }) { entry ->
            GlossaryEntryCard(
              entry = entry,
              initiallyExpanded = filtered.size <= 2 ||
                (initialQuery.isNotBlank() && entry.shortTag.equals(initialQuery.trim(), ignoreCase = true)),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun GlossaryEntryCard(
  entry: GlossaryEntry,
  initiallyExpanded: Boolean,
) {
  var expanded by rememberSaveable(entry.id, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, if (expanded) BorderHighlight else BorderSubtle, RoundedCornerShape(12.dp))
      .clickable { expanded = !expanded }
      .padding(12.dp)
      .testTag("glossary_item_${entry.id}"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 36.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = entry.term,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
        Text(
          text = entry.category.labelId,
          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
          color = Ema21Cyan,
        )
      }
      Icon(
        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = if (expanded) "Ringkas" else "Buka detail",
        tint = TextMuted,
      )
    }

    Text(
      text = entry.definition,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    AnimatedVisibility(visible = expanded) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 4.dp)
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        GlossaryDetailRow("Analogi Sederhana", entry.analogy, AmberSignal)
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        GlossaryDetailRow("Fungsi di QuantPulse", entry.appUsage, Ema21Cyan)
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        GlossaryDetailRow("Contoh Angka", entry.exampleNumber, BullishEmerald, isMono = true)
      }
    }
  }
}

@Composable
private fun GlossaryDetailRow(
  label: String,
  body: String,
  accent: androidx.compose.ui.graphics.Color,
  isMono: Boolean = false,
) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
      color = accent,
    )
    Text(
      text = body,
      style = if (isMono) MonoTabularStyle.copy(fontSize = 11.5.sp) else MaterialTheme.typography.bodySmall,
      color = TextPrimary,
    )
  }
}

@Composable
fun GlossaryTermChip(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 9.dp, vertical = 5.dp)
      .testTag("glossary_chip_${label.lowercase().replace(":", "").replace(" ", "_")}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = Ema21Cyan,
      maxLines = 1,
      softWrap = false,
    )
    Icon(
      imageVector = Icons.Default.Info,
      contentDescription = "Definisi $label",
      tint = Ema21Cyan,
      modifier = Modifier.size(13.dp),
    )
  }
}
