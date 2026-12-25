package com.example

import android.app.Application
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.example.ui.QuantPulseViewModel

/**
 * Process-scoped ViewModelStoreOwner so MainActivity and BotTradingForegroundService
 * share the exact same QuantPulseViewModel runtime instance. When the user minimizes
 * or closes the UI, the running bot continues executing inside the Foreground Service
 * until the user explicitly taps "Hentikan Bot".
 */
class QuantPulseApplication :
  Application(),
  ViewModelStoreOwner,
  HasDefaultViewModelProviderFactory {

  override val viewModelStore: ViewModelStore by lazy { ViewModelStore() }

  override val defaultViewModelProviderFactory: ViewModelProvider.Factory by lazy {
    ViewModelProvider.AndroidViewModelFactory.getInstance(this)
  }

  override val defaultViewModelCreationExtras: CreationExtras
    get() = MutableCreationExtras().apply {
      set(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY, this@QuantPulseApplication)
    }

  fun sharedViewModel(): QuantPulseViewModel {
    return ViewModelProvider(
      this,
      defaultViewModelProviderFactory,
    )[QuantPulseViewModel::class.java]
  }
}
