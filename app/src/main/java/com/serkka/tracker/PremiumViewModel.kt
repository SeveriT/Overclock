package com.serkka.tracker

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

class PremiumViewModel(application: Application) : AndroidViewModel(application) {

    private val premiumManager = PremiumManager.getInstance(application)

    val isPremium: StateFlow<Boolean> = premiumManager.isPremium

    fun refresh() {
        premiumManager.refresh()
    }

    fun checkNow(onDone: (Boolean) -> Unit) {
        premiumManager.checkNow(onDone)
    }
}
