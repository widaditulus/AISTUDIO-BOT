package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.quant.BearishEntryGate
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.MarketRegime
import com.example.model.MarketVerdict
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.ui.QuantPulseUiState
import com.example.ui.components.CommandPaletteDialog
import com.example.ui.screens.BotTradingScreen
import com.example.ui.screens.bot.BotDeepLinkRequest
import com.example.ui.screens.bot.BotDeepLinkTarget
import com.example.ui.screens.bot.BotLiveDiagnosticCard
import com.example.ui.screens.bot.BotSubTab
import com.example.ui.screens.bot.BotSubTabSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp14BotNavigationTest {

  @get:Rule
  val composeRule = createComposeRule()

  private val engine = QuantIndicatorEngine()

  @Test
  fun botSubTab_labelChangedToLaporan_whileSaverEnumNameRemainsAnalisa() {
    assertEquals("ANALISA", BotSubTab.ANALISA.name)
    assertEquals("Laporan", BotSubTab.ANALISA.label)

    with(BotSubTabSaver) {
      val scope = androidx.compose.runtime.saveable.SaverScope { true }
      assertEquals("ANALISA", scope.save(BotSubTab.ANALISA))
      assertEquals(BotSubTab.ANALISA, restore("ANALISA"))
      assertEquals(BotSubTab.ANALISA, restore("AKTIVITAS"))
    }
  }

  @Test
  fun diagnosticCard_showsEngineDerivedPassFailChecks_forKenapaBelumBeli() {
    val nowSec = 1_750_000_000L
    val candles15 = (0 until 40).map { i ->
      val p = 100_000.0 - i * 250.0
      OhlcvCandle(nowSec - (40 - i) * ShortTimeframe.M15.durationSec, p + 100.0, p + 200.0, p - 200.0, p, 1_000.0)
    }
    val candles1d = (0 until 220).map { i ->
      val p = 120_000.0 - i * 80.0
      OhlcvCandle(nowSec - (220 - i) * MacroTimeframe.D1.durationSec, p + 100.0, p + 200.0, p - 200.0, p, 5_000.0)
    }
    val shortMap = mapOf(ShortTimeframe.M5 to candles15, ShortTimeframe.M15 to candles15, ShortTimeframe.M60 to candles15)
    val longMap = mapOf(MacroTimeframe.H4 to candles1d, MacroTimeframe.D1 to candles1d)
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(
        exchange = Exchange.INDODAX,
        symbol = "BTC/IDR",
        lastPrice = candles15.last().close,
        high24h = candles15.last().close * 1.02,
        low24h = candles15.last().close * 0.98,
        change24hPct = -1.5,
        latencyMs = 45L,
        fetchedAtMillis = nowSec * 1_000L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    ).copy(marketRegime = MarketRegime.BEARISH_CORRECTION, verdict = MarketVerdict.BEARISH_TREND)

    val config = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
    )
    val diagnostic = engine.computeBotSignalDiagnostic(
      config = config,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
      nowSec = nowSec,
    )

    // Engine checks must match the exact same evaluators (BearishEntryGate & evaluateStrategySignal)
    val resolved = BearishEntryGate.resolveEntryCandlesWithTimeframe(config.entryTimeframe, shortMap)
    val gate = BearishEntryGate.evaluate(
      analysis = analysis,
      evalCandles = resolved.candles,
      shortTermCandles = shortMap,
      config = config,
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
      resolvedTimeframe = resolved.timeframe,
      nowSec = nowSec,
    )
    val signal = engine.evaluateStrategySignal(
      strategy = config.strategy,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      nowSec = nowSec,
    )
    assertTrue("BotSignalDiagnostic.checks tidak boleh kosong", diagnostic.checks.isNotEmpty())
    val signalCheck = diagnostic.checks.first { it.id == "strategy_signal" }
    val gateCheck = diagnostic.checks.first { it.id == "bearish_macro_gate" }
    assertEquals(signal.triggered, signalCheck.passed)
    assertEquals(!gate.isBlocked, gateCheck.passed)
    assertFalse(diagnostic.isReadyToBuy)

    composeRule.setContent {
      Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
        BotLiveDiagnosticCard(
          diagnostic = diagnostic,
          botState = BotState(config = config),
          onApplySpotBuyLowPreset = {},
        )
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Kenapa belum beli?", substring = true).assertIsDisplayed()
    composeRule.onNodeWithTag("diagnostic_check_strategy_signal").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("diagnostic_check_bearish_macro_gate").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun botTradingScreen_kontrolProminentPositionsAndCollapsibleRisk_andLaporanExcludesRiskCards() {
    val activePos = OpenPosition(
      id = "pos-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      entryPrice = 1_000_000_000.0,
      currentPrice = 1_015_000_000.0,
      breakEvenPrice = 1_006_350_000.0,
      capitalAllocated = 1_000_000.0,
      acquiredCoinQty = 0.001,
      entryFeeAndTaxPaid = 2_111.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = 0.86,
      unrealizedNetPnlValue = 8_600.0,
      openedAtLabel = "10:00",
      isLiveOrder = false,
    )
    val uiState = QuantPulseUiState(
      botState = BotState(
        isRunning = true,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
        config = BotConfig(targetExchange = Exchange.INDODAX, activePairs = setOf("BTC/IDR")),
        openPositions = listOf(activePos),
      ),
    )

    composeRule.setContent {
      BotTradingScreen(
        uiState = uiState,
        onSelectExecutionMode = {},
        onVerifyLiveApiKey = { _, _, _, _ -> },
        onClearLiveApiKey = {},
        onOpenWalletModal = {},
        onRequestToggleBot = {},
        onSelectBotExchange = {},
        onSelectStrategy = {},
        onSwitchToBearishDefensive = {},
        onApplySpotBuyLowPreset = {},
        onSaveBotConfig = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
        onManualPaperBuy = {},
        onClosePositionNow = {},
        onRefreshLiveHoldings = {},
        onOpenPolicyMonitor = {},
        onCheckPoliciesNow = {},
        onOpenFeeEditor = {},
        onRefreshAdvisory = {},
        onApplyRecommendedStrategy = {},
        onFeedbackMessage = {},
      )
    }
    composeRule.waitForIdle()

    // Status, Start/Stop & Active Positions prominent on Kontrol
    composeRule.onNodeWithTag("sticky_bot_action_bar").assertIsDisplayed()
    composeRule.onNodeWithTag("master_bot_toggle_button").assertIsDisplayed()
    composeRule.onNodeWithTag("kontrol_active_positions_card").assertIsDisplayed()

    // Risk config & profit guard collapsed by default under Kontrol collapsible toggle
    assertEquals(0, composeRule.onAllNodesWithTag("bot_risk_config_card").fetchSemanticsNodes().size)
    composeRule.onNodeWithTag("bot_trading_lazy_list")
      .performScrollToNode(hasTestTag("kontrol_toggle_risk_strategy"))
    composeRule.onNodeWithTag("kontrol_toggle_risk_strategy").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("bot_trading_lazy_list")
      .performScrollToNode(hasTestTag("bot_risk_config_card"))
    assertTrue(composeRule.onAllNodesWithTag("bot_risk_config_card").fetchSemanticsNodes().isNotEmpty())
    composeRule.onNodeWithTag("bot_trading_lazy_list")
      .performScrollToNode(hasTestTag("profit_only_guard_card"))
    assertTrue(composeRule.onAllNodesWithTag("profit_only_guard_card").fetchSemanticsNodes().isNotEmpty())

    // Laporan tab uses new label and no longer renders risk config / profit guard
    composeRule.onNodeWithText("Laporan").performClick()
    composeRule.waitForIdle()
    assertEquals(0, composeRule.onAllNodesWithTag("bot_risk_config_card").fetchSemanticsNodes().size)
    assertEquals(0, composeRule.onAllNodesWithTag("profit_only_guard_card").fetchSemanticsNodes().size)
  }

  @Test
  fun botTradingScreen_handlesDeepLinkRequestForRiskSettings() {
    var consumed = false
    val uiState = QuantPulseUiState(
      botState = BotState(executionMode = BotExecutionMode.PAPER_SIMULATION),
      botNavigationRequest = BotDeepLinkRequest(target = BotDeepLinkTarget.RISK_SETTINGS, requestId = 999L),
    )

    composeRule.setContent {
      BotTradingScreen(
        uiState = uiState,
        onSelectExecutionMode = {},
        onVerifyLiveApiKey = { _, _, _, _ -> },
        onClearLiveApiKey = {},
        onOpenWalletModal = {},
        onRequestToggleBot = {},
        onSelectBotExchange = {},
        onSelectStrategy = {},
        onSwitchToBearishDefensive = {},
        onApplySpotBuyLowPreset = {},
        onSaveBotConfig = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
        onManualPaperBuy = {},
        onClosePositionNow = {},
        onRefreshLiveHoldings = {},
        onOpenPolicyMonitor = {},
        onCheckPoliciesNow = {},
        onOpenFeeEditor = {},
        onRefreshAdvisory = {},
        onApplyRecommendedStrategy = {},
        onFeedbackMessage = {},
        onConsumeBotNavigationRequest = { consumed = true },
      )
    }
    composeRule.waitForIdle()

    assertTrue(consumed)
    assertTrue(composeRule.onAllNodesWithTag("bot_risk_config_card").fetchSemanticsNodes().isNotEmpty())
  }

  @Test
  fun commandPaletteDialog_hasDirectLinksToPositionsLogsRiskAndApi() {
    var wentPositions = false
    var wentLogs = false
    var wentRisk = false
    var wentApi = false

    composeRule.setContent {
      CommandPaletteDialog(
        onGoAnalysis = {},
        onGoBot = {},
        onGoBotPositions = { wentPositions = true },
        onGoBotLogs = { wentLogs = true },
        onGoBotRiskSettings = { wentRisk = true },
        onGoBotApi = { wentApi = true },
        onGoCalculator = {},
        onOpenCoinPicker = {},
        onOpenGlossary = {},
        onOpenSettings = {},
        onDismiss = {},
      )
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("command_palette_list")
      .performScrollToNode(hasTestTag("command_action_go_bot_positions"))
    composeRule.onNodeWithTag("command_action_go_bot_positions").performClick()
    composeRule.onNodeWithTag("command_palette_list")
      .performScrollToNode(hasTestTag("command_action_go_bot_logs"))
    composeRule.onNodeWithTag("command_action_go_bot_logs").performClick()
    composeRule.onNodeWithTag("command_palette_list")
      .performScrollToNode(hasTestTag("command_action_go_bot_risk"))
    composeRule.onNodeWithTag("command_action_go_bot_risk").performClick()
    composeRule.onNodeWithTag("command_palette_list")
      .performScrollToNode(hasTestTag("command_action_go_bot_api"))
    composeRule.onNodeWithTag("command_action_go_bot_api").performClick()

    assertTrue(wentPositions)
    assertTrue(wentLogs)
    assertTrue(wentRisk)
    assertTrue(wentApi)
  }
}
