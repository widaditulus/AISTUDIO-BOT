package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.bot.BotPositionLevelOverlay
import com.example.data.bot.BotTradingChartMapper
import com.example.data.bot.ClampedChartLevel
import com.example.data.bot.MappedBotChartData
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.model.ClosedTradeRecord
import com.example.model.MarketAnalysisState
import com.example.model.OpenPosition
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.AmberSignalSoft
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BearishRoseSoft
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.BullishEmeraldSoft
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class BotLedgerFilter(val label: String) {
  ALL("Semua"),
  BUY_ACTIVE("Berhasil BUY"),
  SELL_CLOSED("Berhasil SELL"),
}

@Composable
fun LiveBotTradingTerminalCard(
  botState: BotState,
  monitorPair: String,
  selectedChartTf: ChartTimeframe,
  analysis: MarketAnalysisState?,
  livePricesSnapshot: Map<String, Double>,
  change24hByKey: Map<String, Double>,
  isRefreshing: Boolean,
  onSelectPair: (String) -> Unit,
  onSelectTimeframe: (ChartTimeframe) -> Unit,
  onRefreshNow: () -> Unit,
  onClosePositionNow: (String) -> Unit,
  onOpenFullScreen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val exchange = botState.config.targetExchange
  val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val openPositions = remember(botState.openPositions, isLiveMode) {
    botState.openPositions.filter { it.isLiveOrder == isLiveMode }
  }
  val closedTrades = remember(botState.closedTrades, isLiveMode) {
    botState.closedTrades.filter { it.isLiveOrder == isLiveMode }
  }
  val selectablePairs = remember(botState.config.activePairs, openPositions, closedTrades, monitorPair) {
    (listOf(monitorPair) +
      botState.config.activePairs.toList() +
      openPositions.filter { it.exchange == exchange }.map { it.pair } +
      closedTrades.filter { it.exchange == exchange }.map { it.pair } +
      exchange.pairs.take(7))
      .distinct()
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(
        width = 1.dp,
        color = if (botState.isRunning) BullishEmerald.copy(alpha = 0.45f) else BorderSubtle,
        shape = RoundedCornerShape(16.dp),
      )
      .padding(14.dp)
      .testTag("live_bot_trading_terminal_card"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    TerminalHeaderBar(
      botState = botState,
      monitorPair = monitorPair,
      analysis = analysis,
      livePricesSnapshot = livePricesSnapshot,
      change24hByKey = change24hByKey,
      isRefreshing = isRefreshing,
      isFullscreen = false,
      onRefreshNow = onRefreshNow,
      onToggleFullScreen = onOpenFullScreen,
      onToggleBot = null,
    )

    TerminalChartAndPositionsBody(
      botState = botState,
      monitorPair = monitorPair,
      selectedChartTf = selectedChartTf,
      analysis = analysis,
      livePricesSnapshot = livePricesSnapshot,
      openPositions = openPositions,
      closedTrades = closedTrades,
      selectablePairs = selectablePairs,
      chartHeight = 200.dp,
      maxListItemsPerSection = 6,
      onSelectPair = onSelectPair,
      onSelectTimeframe = onSelectTimeframe,
      onClosePositionNow = onClosePositionNow,
    )
  }
}

@Composable
fun LiveBotTradingMonitorDialog(
  botState: BotState,
  monitorPair: String,
  selectedChartTf: ChartTimeframe,
  analysis: MarketAnalysisState?,
  livePricesSnapshot: Map<String, Double>,
  change24hByKey: Map<String, Double>,
  isRefreshing: Boolean,
  onSelectPair: (String) -> Unit,
  onSelectTimeframe: (ChartTimeframe) -> Unit,
  onRefreshNow: () -> Unit,
  onClosePositionNow: (String) -> Unit,
  onRequestToggleBot: () -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler { onDismiss() }

  val exchange = botState.config.targetExchange
  val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val openPositions = remember(botState.openPositions, isLiveMode) {
    botState.openPositions.filter { it.isLiveOrder == isLiveMode }
  }
  val closedTrades = remember(botState.closedTrades, isLiveMode) {
    botState.closedTrades.filter { it.isLiveOrder == isLiveMode }
  }
  val selectablePairs = remember(botState.config.activePairs, openPositions, closedTrades, monitorPair) {
    (listOf(monitorPair) +
      botState.config.activePairs.toList() +
      openPositions.filter { it.exchange == exchange }.map { it.pair } +
      closedTrades.filter { it.exchange == exchange }.map { it.pair } +
      exchange.pairs.take(4))
      .distinct()
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false,
    ),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("live_bot_fullscreen_dialog"),
      color = ObsidianBg,
    ) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        item {
          TerminalHeaderBar(
            botState = botState,
            monitorPair = monitorPair,
            analysis = analysis,
            livePricesSnapshot = livePricesSnapshot,
            change24hByKey = change24hByKey,
            isRefreshing = isRefreshing,
            isFullscreen = true,
            onRefreshNow = onRefreshNow,
            onToggleFullScreen = onDismiss,
            onToggleBot = onRequestToggleBot,
          )
        }
        item {
          TerminalChartAndPositionsBody(
            botState = botState,
            monitorPair = monitorPair,
            selectedChartTf = selectedChartTf,
            analysis = analysis,
            livePricesSnapshot = livePricesSnapshot,
            openPositions = openPositions,
            closedTrades = closedTrades,
            selectablePairs = selectablePairs,
            chartHeight = 250.dp,
            maxListItemsPerSection = 30,
            onSelectPair = onSelectPair,
            onSelectTimeframe = onSelectTimeframe,
            onClosePositionNow = onClosePositionNow,
          )
        }
      }
    }
  }
}

@Composable
private fun TerminalHeaderBar(
  botState: BotState,
  monitorPair: String,
  analysis: MarketAnalysisState?,
  livePricesSnapshot: Map<String, Double>,
  change24hByKey: Map<String, Double>,
  isRefreshing: Boolean,
  isFullscreen: Boolean,
  onRefreshNow: () -> Unit,
  onToggleFullScreen: () -> Unit,
  onToggleBot: (() -> Unit)?,
) {
  val exchange = botState.config.targetExchange
  val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val quote = exchange.quoteCurrencyForPair(monitorPair)
  val snapshotKey = "${exchange.id}|$monitorPair"
  val livePrice = livePricesSnapshot[snapshotKey]
    ?: analysis?.takeIf { it.exchange == exchange && it.symbol == monitorPair }?.price
    ?: 0.0
  val changePct = change24hByKey[snapshotKey]
    ?: analysis?.takeIf { it.exchange == exchange && it.symbol == monitorPair }?.change24h
    ?: 0.0

  val pulseAlpha = if (botState.isRunning) {
    val pulse = rememberInfiniteTransition(label = "terminal_live_pulse")
    val animated by pulse.animateFloat(
      initialValue = 1f,
      targetValue = 0.25f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 750),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "terminal_pulse_alpha",
    )
    animated
  } else {
    0.85f
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        Box(
          modifier = Modifier
            .size(10.dp)
            .alpha(pulseAlpha)
            .clip(CircleShape)
            .background(if (botState.isRunning) BullishEmerald else AmberSignal),
        )
        Column {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ShowChart,
              contentDescription = "Layar Trading Bot Realtime",
              tint = if (botState.isRunning) BullishEmerald else Ema21Cyan,
              modifier = Modifier.size(17.dp),
            )
            Text(
              text = "Monitor Trading Bot",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary, softWrap = true,
            )
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (isLiveMode) BullishEmeraldSoft else AmberSignalSoft)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
              Text(
                text = if (isLiveMode) "Akun Asli" else "Simulasi",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (isLiveMode) BullishEmerald else AmberSignal,
              )
            }
          }
          Text(
            text = "${exchange.displayName} • ${botState.config.activePairs.size} Pair Aktif • ${if (botState.isRunning) "Pantauan Real-Time" else "Riwayat & Posisi"}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted, softWrap = true,
          )
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = onRefreshNow,
          enabled = !isRefreshing,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("bot_terminal_refresh_button"),
        ) {
          if (isRefreshing) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              color = Ema21Cyan,
              strokeWidth = 2.dp,
            )
          } else {
            Icon(
              imageVector = Icons.Default.Sync,
              contentDescription = "Segarkan Chart Bot",
              tint = Ema21Cyan,
            )
          }
        }
        IconButton(
          onClick = onToggleFullScreen,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(if (isFullscreen) "bot_terminal_close_fullscreen_button" else "bot_terminal_fullscreen_button"),
        ) {
          Icon(
            imageVector = if (isFullscreen) Icons.Default.Close else Icons.Default.Fullscreen,
            contentDescription = if (isFullscreen) "Tutup Layar Penuh" else "Buka Layar Penuh",
            tint = TextPrimary,
          )
        }
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .padding(horizontal = 12.dp, vertical = 9.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = monitorPair,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = if (analysis?.isWebSocketLive == true) "Feed WebSocket Aktif" else "Pembaruan Tiap 3 Detik",
          style = MaterialTheme.typography.labelSmall,
          color = if (analysis?.isWebSocketLive == true) BullishEmerald else TextMuted,
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = if (livePrice > 0.0) CurrencyFormatter.formatPrice(livePrice, quote) else "Memuat harga...",
            style = MonoTabularStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          val deltaColor = if (changePct >= 0.0) BullishEmerald else BearishRose
          Text(
            text = "${CurrencyFormatter.formatSignedPercent(changePct)} (24j)",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = deltaColor,
          )
        }
        if (onToggleBot != null) {
          Button(
            onClick = onToggleBot,
            colors = ButtonDefaults.buttonColors(
              containerColor = if (botState.isRunning) BearishRose else BullishEmerald,
              contentColor = if (botState.isRunning) TextPrimary else ObsidianBg,
            ),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("bot_terminal_fullscreen_toggle_bot"),
          ) {
            Icon(
              imageVector = if (botState.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
              contentDescription = if (botState.isRunning) "Hentikan Bot" else "Aktifkan Bot",
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = if (botState.isRunning) "Stop" else "Start",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TerminalChartAndPositionsBody(
  botState: BotState,
  monitorPair: String,
  selectedChartTf: ChartTimeframe,
  analysis: MarketAnalysisState?,
  livePricesSnapshot: Map<String, Double>,
  openPositions: List<OpenPosition>,
  closedTrades: List<ClosedTradeRecord>,
  selectablePairs: List<String>,
  chartHeight: Dp,
  maxListItemsPerSection: Int,
  onSelectPair: (String) -> Unit,
  onSelectTimeframe: (ChartTimeframe) -> Unit,
  onClosePositionNow: (String) -> Unit,
) {
  val exchange = botState.config.targetExchange
  val quote = exchange.quoteCurrencyForPair(monitorPair)
  val matchingAnalysis = analysis?.takeIf { it.exchange == exchange && it.symbol == monitorPair }
  val chartPoints = remember(matchingAnalysis, selectedChartTf) {
    matchingAnalysis?.chartSeriesByTf?.get(selectedChartTf).orEmpty()
  }
  val livePrice = livePricesSnapshot["${exchange.id}|$monitorPair"] ?: matchingAnalysis?.price

  val mappedChart = remember(
    exchange,
    monitorPair,
    chartPoints,
    openPositions,
    closedTrades,
    botState.config,
    livePrice,
  ) {
    BotTradingChartMapper.mapChartOverlays(
      exchange = exchange,
      pair = monitorPair,
      points = chartPoints,
      openPositions = openPositions,
      closedTrades = closedTrades,
      config = botState.config,
      livePrice = livePrice,
    )
  }

  var filterMode by remember { mutableStateOf(BotLedgerFilter.ALL) }

  // Pair selector chips
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    selectablePairs.forEach { pair ->
      val selected = pair == monitorPair
      val hasOpenBuy = openPositions.any { it.exchange == exchange && it.pair == pair }
      val hasClosedSell = closedTrades.any { it.exchange == exchange && it.pair == pair }
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(9.dp))
          .background(if (selected) Ema21Cyan.copy(alpha = 0.20f) else ElevatedSurface)
          .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(9.dp))
          .clickable { onSelectPair(pair) }
          .padding(horizontal = 10.dp, vertical = 8.dp)
          .testTag("bot_terminal_pair_${pair.replace('/', '_')}"),
        contentAlignment = Alignment.Center,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          if (hasOpenBuy) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(BullishEmerald),
            )
          } else if (hasClosedSell) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(AmberSignal),
            )
          }
          Text(
            text = pair,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (selected) Ema21Cyan else TextSecondary,
          )
        }
      }
    }
    // Trailing breathing room so the last chip is never hard-clipped at 360dp.
    Spacer(modifier = Modifier.width(12.dp))
  }

  // Timeframe selector + marker legend
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
      ChartTimeframe.entries.forEach { tf ->
        val active = tf == selectedChartTf
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) BullishEmeraldSoft else ElevatedSurface)
            .border(1.dp, if (active) BullishEmerald else BorderSubtle, RoundedCornerShape(8.dp))
            .clickable { onSelectTimeframe(tf) }
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag("bot_terminal_tf_${tf.label.lowercase()}"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = tf.label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (active) BullishEmerald else TextSecondary,
          )
        }
      }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      TerminalLegendBadge(color = BullishEmerald, text = "Beli")
      TerminalLegendBadge(color = BearishRose, text = "Jual")
      TerminalLegendBadge(color = AmberSignal, text = "BEP")
    }
  }

  // Live Interactive Execution Chart
  LiveBotExecutionChart(
    points = chartPoints,
    mappedData = mappedChart,
    quoteCurrency = quote,
    isRunning = botState.isRunning,
    chartHeight = chartHeight,
    antiCutlossEnabled = botState.config.isProfitOnlyGuardActive,
    dcaTriggerDropPct = botState.config.dcaTriggerDropPct,
  )

  // Summary strip of active BUY and completed SELL counts
  val totalWins = closedTrades.count { it.netPnlValue >= 0.0 }
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    TerminalSummaryChip(
      title = "Beli Aktif",
      value = "${openPositions.size} Posisi",
      accent = BullishEmerald,
      modifier = Modifier.weight(1f),
    )
    TerminalSummaryChip(
      title = "Jual Selesai",
      value = "${closedTrades.size} Trade",
      accent = Ema21Cyan,
      modifier = Modifier.weight(1f),
    )
    TerminalSummaryChip(
      title = "Win / Total",
      value = "$totalWins/${closedTrades.size}",
      accent = AmberSignal,
      modifier = Modifier.weight(1f),
    )
  }

  // Filter tabs for BUY / SELL ledger
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    BotLedgerFilter.entries.forEach { tab ->
      val active = filterMode == tab
      val countSuffix = when (tab) {
        BotLedgerFilter.ALL -> " (${openPositions.size + closedTrades.size})"
        BotLedgerFilter.BUY_ACTIVE -> " (${openPositions.size})"
        BotLedgerFilter.SELL_CLOSED -> " (${closedTrades.size})"
      }
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(50))
          .background(if (active) Ema21Cyan.copy(alpha = 0.16f) else ElevatedSurface)
          .clickable { filterMode = tab }
          .padding(horizontal = 12.dp, vertical = 7.dp)
          .testTag("bot_terminal_filter_${tab.name.lowercase()}"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = tab.label + countSuffix,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = if (active) Ema21Cyan else TextSecondary,
        )
      }
    }
  }

  val showBuys = filterMode == BotLedgerFilter.ALL || filterMode == BotLedgerFilter.BUY_ACTIVE
  val showSells = filterMode == BotLedgerFilter.ALL || filterMode == BotLedgerFilter.SELL_CLOSED

  if (showBuys) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "Posisi Berhasil BUY (Aktif Dipantau)",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = BullishEmerald,
      )
      if (openPositions.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(10.dp),
        ) {
          Text(
            text = if (botState.isRunning) {
              "Bot aktif memindai sinyal entry terbaik. Posisi BUY baru akan muncul otomatis di sini & di grafik."
            } else {
              "Belum ada posisi BUY aktif. Aktifkan Bot atau lakukan entry BUY."
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
      } else {
        openPositions.take(maxListItemsPerSection).forEach { pos ->
          val effLive = livePricesSnapshot["${pos.exchange.id}|${pos.pair}"] ?: pos.currentPrice
          val tpFactor = 1.0 + (botState.config.takeProfitPercent.coerceAtLeast(0.1) / 100.0)
          val guardPct = if (botState.config.isProfitOnlyGuardActive) {
            botState.config.dcaTriggerDropPct.coerceIn(0.5, 25.0)
          } else {
            botState.config.stopLossPercent.coerceAtLeast(0.1)
          }
          val slFactor = (1.0 - (guardPct / 100.0)).coerceAtLeast(0.01)
          ActiveBuyPositionMonitorCard(
            position = pos,
            livePrice = effLive,
            takeProfitPrice = pos.entryPrice * tpFactor,
            stopLossPrice = pos.entryPrice * slFactor,
            antiCutlossEnabled = botState.config.isProfitOnlyGuardActive,
            onSellNow = { onClosePositionNow(pos.id) },
          )
        }
      }
    }
  }

  if (showSells) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = "Riwayat Berhasil SELL (Selesai)",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
      if (closedTrades.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(10.dp),
        ) {
          Text(
            text = "Belum ada eksekusi SELL selesai pada mode ini. Ketika Take Profit / Stop Loss / Sell tersentuh, hasil profit & penanda ▼ SELL tampil di sini.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
      } else {
        closedTrades.take(maxListItemsPerSection).forEach { trade ->
          ClosedSellTradeMonitorCard(trade = trade)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveBotExecutionChart(
  points: List<ChartPoint>,
  mappedData: MappedBotChartData,
  quoteCurrency: String,
  isRunning: Boolean,
  chartHeight: Dp,
  antiCutlossEnabled: Boolean,
  dcaTriggerDropPct: Double,
) {
  var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

  val liveRingAlpha = if (isRunning) {
    val pulse = rememberInfiniteTransition(label = "chart_live_dot_pulse")
    val animated by pulse.animateFloat(
      initialValue = 0.75f,
      targetValue = 0.15f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 900),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "chart_live_ring_alpha",
    )
    animated
  } else {
    0.35f
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(ElevatedSurface)
      .padding(11.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (points.size < 2) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(chartHeight),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Menunggu feed candlestick real-time...",
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      }
      return@Column
    }

    // OHLC-anchored plot window: distant TP/BEP/SL overlays can no longer flatten candles.
    val minVal = mappedData.plotMinValue.takeIf { it.isFinite() } ?: 0.0
    val maxVal = mappedData.plotMaxValue.takeIf { it.isFinite() } ?: (minVal + 1.0)
    val range = (maxVal - minVal).takeIf { it > 0.0 && it.isFinite() }
      ?: (maxVal * 0.02).coerceAtLeast(1e-8)

    // Interactive readout bar (either hovered bar + nearby marker or latest live bar)
    val inspectIdx = selectedIndex ?: points.lastIndex
    val inspectPoint = points[inspectIdx]
    val nearbyMarker = remember(mappedData.markers, inspectIdx) {
      mappedData.markers.minByOrNull { abs(it.pointIndex - inspectIdx) }
        ?.takeIf { abs(it.pointIndex - inspectIdx) <= 2 }
        // Keep the active-position badge visible even when its pin is far from the
        // inspected/latest bar, instead of silently replacing it with EMA9.
        ?: mappedData.markers.lastOrNull { it.isActivePosition && it.isBuy }
    }
    // The level strip, TP/BEP lines and the BUY badge must describe the same position.
    // Marker ids are "open-buy-<positionId>"; fall back to the first overlay only when
    // no matching position exists.
    val primaryOverlay: BotPositionLevelOverlay? = remember(mappedData.levelOverlays, nearbyMarker) {
      val markerPositionId = nearbyMarker?.id?.removePrefix("open-buy-")
      mappedData.levelOverlays.firstOrNull { it.positionId == markerPositionId }
        ?: mappedData.levelOverlays.firstOrNull()
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = "${inspectPoint.label} · ${CurrencyFormatter.formatPrice(inspectPoint.price, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
        softWrap = true,
      )
      nearbyMarker?.let { marker ->
        val markerColor = when {
          marker.isBuy -> BullishEmerald
          (marker.netPnlPct ?: 0.0) >= 0.0 -> BullishEmerald
          else -> BearishRose
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(markerColor.copy(alpha = 0.16f))
            .border(1.dp, markerColor.copy(alpha = 0.45f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = "${marker.label} @ ${CurrencyFormatter.formatPrice(marker.price, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = markerColor,
            softWrap = true,
          )
        }
      }
      Text(
        text = "EMA9 ${CurrencyFormatter.formatPrice(inspectPoint.ema9, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = AmberSignal,
        softWrap = true,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(chartHeight),
    ) {
      Canvas(
        modifier = Modifier
          .fillMaxSize()
          .testTag("bot_live_chart_canvas")
          .pointerInput(points) {
            detectTapGestures { offset ->
              val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
              selectedIndex = (ratio * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
            }
          }
          .pointerInput(points) {
            detectDragGestures(
              onDragEnd = {},
              onDragCancel = {},
            ) { change, _ ->
              change.consume()
              val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
              selectedIndex = (ratio * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
            }
          },
      ) {
        val w = size.width
        val h = size.height
        val topPad = 14.dp.toPx()
        val bottomPad = 14.dp.toPx()
        val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)

        fun yFor(value: Double): Float {
          val safe = value.takeIf { it.isFinite() } ?: minVal
          val norm = ((safe - minVal) / range).toFloat().coerceIn(0f, 1f)
          return topPad + usableH * (1f - norm)
        }

        fun xFor(index: Int): Float =
          (index.toFloat() / (points.size - 1).toFloat()) * w

        val gridDash = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
        val levelDash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)

        val maxVol = points.maxOfOrNull { it.volume.takeIf { v -> v.isFinite() && v > 0.0 } ?: 0.0 } ?: 0.0

        // Subtle grid
        listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
          val gy = topPad + usableH * frac
          drawLine(
            color = BorderSubtle.copy(alpha = 0.75f),
            start = Offset(0f, gy),
            end = Offset(w, gy),
            strokeWidth = 1.dp.toPx(),
            pathEffect = gridDash,
          )
        }

        // Translucent bottom Volume Histogram
        if (maxVol > 0.0) {
          val volBandH = usableH * 0.2f
          val barWidth = (w / points.size.toFloat() * 0.6f).coerceIn(2.dp.toPx(), 10.dp.toPx())
          val baselineY = h - bottomPad
          points.forEachIndexed { idx, pt ->
            val v = pt.volume.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            if (v > 0.0) {
              val barH = ((v / maxVol).toFloat().coerceIn(0.04f, 1f)) * volBandH
              val cx = xFor(idx)
              val isUpBar = pt.isBullishCandle
              drawRect(
                color = if (isUpBar) BullishEmerald.copy(alpha = 0.24f) else BearishRose.copy(alpha = 0.22f),
                topLeft = Offset((cx - barWidth / 2f).coerceAtLeast(0f), baselineY - barH),
                size = androidx.compose.ui.geometry.Size(barWidth, barH),
              )
            }
          }
        }

        // EMA9 and EMA21 paths
        val ema9Path = Path()
        val ema21Path = Path()
        points.forEachIndexed { i, pt ->
          val x = xFor(i)
          val y9 = yFor(pt.ema9)
          val y21 = yFor(pt.ema21)
          if (i == 0) {
            ema9Path.moveTo(x, y9)
            ema21Path.moveTo(x, y21)
          } else {
            ema9Path.lineTo(x, y9)
            ema21Path.lineTo(x, y21)
          }
        }

        // Subtle OHLC candlestick wicks & bodies behind EMA overlays and execution markers
        val candleStep = w / points.size.coerceAtLeast(1).toFloat()
        val bodyWidth = (candleStep * 0.70f).coerceIn(2.dp.toPx(), 10.dp.toPx())
        val wickWidth = 1.1.dp.toPx()
        val minBodyH = 1.dp.toPx()
        points.forEachIndexed { i, pt ->
          val cx = xFor(i)
          val yHigh = yFor(pt.high)
          val yLow = yFor(pt.low)
          val yOpen = yFor(pt.open)
          val yClose = yFor(pt.close)
          val candleColor = if (pt.isBullishCandle) BullishEmerald else BearishRose
          drawLine(
            color = candleColor.copy(alpha = 0.65f),
            start = Offset(cx, yHigh),
            end = Offset(cx, yLow),
            strokeWidth = wickWidth,
            cap = StrokeCap.Round,
          )
          val bodyTop = minOf(yOpen, yClose)
          val bodyH = kotlin.math.abs(yClose - yOpen).coerceAtLeast(minBodyH)
          drawRect(
            color = candleColor.copy(alpha = 0.72f),
            topLeft = Offset((cx - bodyWidth / 2f).coerceIn(0f, (w - bodyWidth).coerceAtLeast(0f)), bodyTop),
            size = androidx.compose.ui.geometry.Size(bodyWidth, bodyH),
          )
        }

        drawPath(
          path = ema21Path,
          color = Ema21Cyan.copy(alpha = 0.9f),
          style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
          path = ema9Path,
          color = AmberSignal.copy(alpha = 0.9f),
          style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Active BUY Position Level Overlays: TP / BEP / ENTRY / SL
        primaryOverlay?.let { lvl ->
          val levels = listOf(
            lvl.takeProfitPrice to BullishEmerald,
            lvl.breakEvenPrice to AmberSignal,
            lvl.entryPrice to Ema21Cyan,
            lvl.stopLossPrice to BearishRose,
          )
          levels.forEach { (priceLevel, lvlColor) ->
            val ly = yFor(priceLevel)
            drawLine(
              color = lvlColor.copy(alpha = 0.78f),
              start = Offset(0f, ly),
              end = Offset(w, ly),
              strokeWidth = 1.3.dp.toPx(),
              pathEffect = levelDash,
            )
          }
        }

        // Closed BUY -> SELL connecting spans
        mappedData.tradeSpans.forEach { span ->
          val startX = xFor(span.entryIndex)
          val startY = yFor(span.entryPrice)
          val endX = xFor(span.exitIndex)
          val endY = yFor(span.exitPrice)
          val spanColor = if (span.isWin) BullishEmerald else BearishRose
          drawLine(
            color = spanColor.copy(alpha = 0.75f),
            start = Offset(startX, startY),
            end = Offset(endX, endY),
            strokeWidth = 1.8.dp.toPx(),
            pathEffect = levelDash,
          )
        }

        // Live dot is painted BEFORE the execution markers so a BUY/SELL pin on the
        // last 4H/1D bar is never swallowed by the dot.
        val liveX = xFor(points.lastIndex)
        val liveY = yFor(points.last().price)
        val lineColor = if (points.last().price >= points.first().price) BullishEmerald else BearishRose
        drawCircle(
          color = lineColor.copy(alpha = liveRingAlpha),
          radius = 8.dp.toPx(),
          center = Offset(liveX, liveY),
        )
        drawCircle(
          color = ObsidianBg,
          radius = 5.dp.toPx(),
          center = Offset(liveX, liveY),
        )
        drawCircle(
          color = lineColor,
          radius = 3.5.dp.toPx(),
          center = Offset(liveX, liveY),
        )

        // Execution Markers (▲ BUY and ▼ SELL). The anchor stays exactly on
        // priceToY(executionPrice); only the badge is shifted into a collision lane.
        val triR = 6.5.dp.toPx()
        val laneGap = 13.dp.toPx()
        mappedData.markers.forEach { marker ->
          val mx = xFor(marker.pointIndex)
          val my = yFor(marker.price)
          val mColor = if (marker.isBuy) BullishEmerald else BearishRose
          if (marker.isActivePosition) {
            drawCircle(
              color = mColor.copy(alpha = 0.25f),
              radius = 12.dp.toPx(),
              center = Offset(mx, my),
            )
          }
          val laneOffset = marker.badgeLane * laneGap
          val badgeY = if (marker.isBuy) my - laneOffset else my + laneOffset
          if (laneOffset > 0f) {
            drawLine(
              color = mColor.copy(alpha = 0.55f),
              start = Offset(mx, my),
              end = Offset(mx, badgeY),
              strokeWidth = 1.dp.toPx(),
            )
          }
          val triPath = Path().apply {
            if (marker.isBuy) {
              moveTo(mx, badgeY - triR * 1.25f)
              lineTo(mx - triR, badgeY + triR * 0.85f)
              lineTo(mx + triR, badgeY + triR * 0.85f)
            } else {
              moveTo(mx, badgeY + triR * 1.25f)
              lineTo(mx - triR, badgeY - triR * 0.85f)
              lineTo(mx + triR, badgeY - triR * 0.85f)
            }
            close()
          }
          drawPath(path = triPath, color = mColor.copy(alpha = if (marker.isEstimatedPlacement) 0.55f else 1f))
          drawPath(
            path = triPath,
            color = ObsidianBg,
            style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
          )
        }

        // Scrub crosshair + live dot on right edge
        selectedIndex?.let { idx ->
          val sx = xFor(idx)
          drawLine(
            color = BorderHighlight,
            start = Offset(sx, 0f),
            end = Offset(sx, h),
            strokeWidth = 1.2.dp.toPx(),
            pathEffect = gridDash,
          )
        }

      }

      // High / Low price labels at top-left & bottom-left
      Text(
        text = CurrencyFormatter.formatPrice(maxVal, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
        modifier = Modifier
          .align(Alignment.TopStart)
          .clip(RoundedCornerShape(4.dp))
          .background(ObsidianBg.copy(alpha = 0.92f))
          .padding(horizontal = 6.dp, vertical = 2.dp),
      )
      Text(
        text = CurrencyFormatter.formatPrice(minVal, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(bottom = 4.dp)
          .clip(RoundedCornerShape(4.dp))
          .background(ObsidianBg.copy(alpha = 0.92f))
          .padding(horizontal = 6.dp, vertical = 2.dp),
      )
      if (mappedData.clampedLevels.isNotEmpty()) {
        Column(
          modifier = Modifier.align(Alignment.TopEnd),
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          mappedData.clampedLevels.filter { it.isAbove }.forEach { level ->
            ClampedLevelChip(level = level, quoteCurrency = quoteCurrency)
          }
        }
        Column(
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(bottom = 4.dp),
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          mappedData.clampedLevels.filterNot { it.isAbove }.forEach { level ->
            ClampedLevelChip(level = level, quoteCurrency = quoteCurrency)
          }
        }
      }
    }

    // Active position target pill strip (TP / BEP / Entry / SL) when open position exists on pair
    if (primaryOverlay != null) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (mappedData.levelOverlays.size > 1) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(5.dp))
              .background(ElevatedSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(5.dp))
              .padding(horizontal = 7.dp, vertical = 4.dp),
          ) {
            Text(
              text = "${primaryOverlay.pair} · #${primaryOverlay.positionId.takeLast(6)}",
              style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
              color = Ema21Cyan,
              softWrap = true,
            )
          }
        }
        TargetLevelChip("TP", primaryOverlay.takeProfitPrice, quoteCurrency, BullishEmerald)
        TargetLevelChip("BEP", primaryOverlay.breakEvenPrice, quoteCurrency, AmberSignal)
        TargetLevelChip("BUY", primaryOverlay.entryPrice, quoteCurrency, Ema21Cyan)
        if (antiCutlossEnabled) {
          val dcaPrice = primaryOverlay.entryPrice * (1.0 - (dcaTriggerDropPct.coerceIn(0.5, 25.0) / 100.0))
          TargetLevelChip("DCA", dcaPrice, quoteCurrency, AmberSignal)
        } else {
          TargetLevelChip("SL", primaryOverlay.stopLossPrice, quoteCurrency, BearishRose)
        }
      }
    }
  }
}

@Composable
private fun ClampedLevelChip(level: ClampedChartLevel, quoteCurrency: String) {
  val color = if (level.isAbove) BullishEmerald else BearishRose
  Text(
    text = "${if (level.isAbove) "↑" else "↓"} ${level.label} ${CurrencyFormatter.formatPrice(level.price, quoteCurrency)}",
    style = MonoTabularStyle.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
    color = color,
    softWrap = true,
    modifier = Modifier
      .clip(RoundedCornerShape(4.dp))
      .background(ObsidianBg.copy(alpha = 0.92f))
      .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
      .padding(horizontal = 5.dp, vertical = 1.5.dp),
  )
}

@Composable
private fun ActiveBuyPositionMonitorCard(
  position: OpenPosition,
  livePrice: Double,
  takeProfitPrice: Double,
  stopLossPrice: Double,
  antiCutlossEnabled: Boolean,
  onSellNow: () -> Unit,
) {
  val quote = position.exchange.quoteCurrencyForPair(position.pair)
  val pnlIsUp = position.unrealizedNetPnlValue >= 0.0
  val pnlColor = if (pnlIsUp) BullishEmerald else BearishRose
  val totalBand = (takeProfitPrice - stopLossPrice).takeIf { it > 0.0 } ?: 1.0
  val progress = ((livePrice - stopLossPrice) / totalBand).toFloat().coerceIn(0f, 1f)
  val bepFraction = ((position.breakEvenPrice - stopLossPrice) / totalBand).toFloat().coerceIn(0f, 1f)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, pnlColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("bot_terminal_buy_card_${position.id}"),
    verticalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(BullishEmeraldSoft)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(
              imageVector = Icons.Default.ArrowUpward,
              contentDescription = "Berhasil Buy",
              tint = BullishEmerald,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = "BUY",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = BullishEmerald,
            )
          }
        }
        Column {
          Text(
            text = "${position.pair} · ${position.exchange.displayName}",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Masuk ${position.openedAtLabel} · ${position.strategy.shortNumberLabel}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = CurrencyFormatter.formatSignedPercent(position.unrealizedNetPnlPercent),
          style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
          color = pnlColor,
        )
        Text(
          text = CurrencyFormatter.formatSignedMoney(position.unrealizedNetPnlValue, quote),
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = pnlColor,
        )
      }
    }

    // Visual SL -> BEP -> TP Progress Track
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(10.dp),
    ) {
      val cy = size.height / 2f
      drawLine(
        color = BorderSubtle,
        start = Offset(0f, cy),
        end = Offset(size.width, cy),
        strokeWidth = 5.dp.toPx(),
        cap = StrokeCap.Round,
      )
      drawLine(
        color = if (livePrice >= position.breakEvenPrice) BullishEmerald else AmberSignal,
        start = Offset(0f, cy),
        end = Offset(size.width * progress, cy),
        strokeWidth = 5.dp.toPx(),
        cap = StrokeCap.Round,
      )
      val bepX = size.width * bepFraction
      drawLine(
        color = AmberSignal,
        start = Offset(bepX, 0f),
        end = Offset(bepX, size.height),
        strokeWidth = 2.dp.toPx(),
      )
      drawCircle(
        color = TextPrimary,
        radius = 4.dp.toPx(),
        center = Offset(size.width * progress, cy),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "BUY ${CurrencyFormatter.formatPrice(position.entryPrice, quote)} → Live ${CurrencyFormatter.formatPrice(livePrice, quote)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = TextSecondary, softWrap = true,
        )
          Text(
            text = when {
              position.breakevenLocked ->
                "BEP Lock ${CurrencyFormatter.formatPrice(stopLossPrice, quote)} · TP ${CurrencyFormatter.formatPrice(takeProfitPrice, quote)}"
              antiCutlossEnabled ->
                "Trigger DCA ${CurrencyFormatter.formatPrice(stopLossPrice, quote)} · TP ${CurrencyFormatter.formatPrice(takeProfitPrice, quote)}"
              else ->
                "SL ${CurrencyFormatter.formatPrice(stopLossPrice, quote)} · TP ${CurrencyFormatter.formatPrice(takeProfitPrice, quote)}"
            },
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = if (position.breakevenLocked) FontWeight.Bold else FontWeight.SemiBold),
            color = if (position.breakevenLocked) BullishEmerald else TextMuted, softWrap = true,
          )
          if (position.breakevenLocked) {
            Text(
              text = "Lantai BEP Terkunci · Modal terlindungi",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = BullishEmerald,
              maxLines = 1,
            )
          }
      }

      OutlinedButton(
        onClick = onSellNow,
        border = BorderStroke(1.dp, BearishRose),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("bot_terminal_sell_now_${position.id}"),
      ) {
        Text(
          text = "Market Sell",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
      }
    }
  }
}

@Composable
private fun ClosedSellTradeMonitorCard(
  trade: ClosedTradeRecord,
) {
  val quote = trade.quoteCurrency
  val isWin = trade.netPnlValue >= 0.0
  val pnlColor = if (isWin) BullishEmerald else BearishRose
  val badgeBg = if (isWin) BullishEmeraldSoft else BearishRoseSoft

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, pnlColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("bot_terminal_sell_card_${trade.id}"),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(badgeBg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(
              imageVector = Icons.Default.ArrowDownward,
              contentDescription = "Berhasil Sell",
              tint = pnlColor,
              modifier = Modifier.size(12.dp),
            )
            Text(
              text = "SELL",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = pnlColor,
            )
          }
        }
        Column {
          Text(
            text = "${trade.pair} · ${trade.exitReason}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary, softWrap = true,
          )
          val timeSpan = if (trade.openedAtLabel.isNotBlank()) {
            "${trade.openedAtLabel} → ${trade.closedAtLabel}"
          } else {
            trade.closedAtLabel
          }
          Text(
            text = "${trade.exchange.displayName} · $timeSpan",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted, softWrap = true,
          )
        }
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = CurrencyFormatter.formatSignedPercent(trade.netPnlPct),
          style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
          color = pnlColor,
        )
        Text(
          text = CurrencyFormatter.formatSignedMoney(trade.netPnlValue, quote),
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = pnlColor,
        )
      }
    }

    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "BUY ${CurrencyFormatter.formatPrice(trade.entryPrice, quote)} → SELL ${CurrencyFormatter.formatPrice(trade.exitPrice, quote)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = TextSecondary,
      )
      Text(
        text = "Fee ${CurrencyFormatter.formatPrice(trade.totalFeeTax, quote)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = AmberSignal,
      )
    }
  }
}

@Composable
private fun TerminalLegendBadge(color: Color, text: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Box(
      modifier = Modifier
        .size(6.dp)
        .clip(CircleShape)
        .background(color),
    )
    Text(
      text = text,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = color,
    )
  }
}

@Composable
private fun TerminalSummaryChip(
  title: String,
  value: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(11.dp))
      .background(ElevatedSurface)
      .padding(horizontal = 9.dp, vertical = 7.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted, softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = accent, softWrap = true,
    )
  }
}

@Composable
private fun TargetLevelChip(
  label: String,
  price: Double,
  quote: String,
  color: Color,
) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(50))
      .background(color.copy(alpha = 0.14f))
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = color,
    )
    Text(
      text = CurrencyFormatter.formatPrice(price, quote),
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = TextPrimary,
    )
  }
}
