package com.example.service

import com.example.model.BotState

/**
 * specialUse avoids the dataSync 6-hour cap, but the system/OEM can still stop
 * the process. The app must never promise guaranteed 24/7 execution, and a
 * timeout must stop the bot consistently.
 */
object BackgroundServicePolicy {
  // Name kept for call-site compatibility; the content reflects specialUse.
  const val DATA_SYNC_WARNING =
    "Service memakai tipe specialUse (menghindari batas 6 jam dataSync), tetapi sistem/OEM tetap dapat menghentikan proses bila baterai dibatasi atau RAM penuh. Set mode baterai 'Tidak Dibatasi'; kelangsungan penuh tidak dijamin."

  fun statusAfterTimeout(botState: BotState): BotState = botState.copy(isRunning = false)

  fun notificationModeText(modeName: String, isRunning: Boolean): String =
    if (isRunning) {
      "$modeName · AKTIF (specialUse; sistem/OEM tetap bisa menghentikan)"
    } else {
      "$modeName · JEDA"
    }
}
