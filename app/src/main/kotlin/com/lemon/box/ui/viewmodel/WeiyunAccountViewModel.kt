/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lemon.box.data.db.WeiyunAccountEntity
import com.lemon.box.data.repository.WeiyunAccountRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** 腾讯微云账号 ViewModel：WebView 扫码登录 Cookie 校验落库。 */
class WeiyunAccountViewModel(
    private val repository: WeiyunAccountRepository
) : ViewModel() {

    val weiyunAccount: StateFlow<WeiyunAccountEntity?> = repository.observeAccount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    private var addNewAccount = false

    fun beginAddAccount() { addNewAccount = true }
    fun cancelAddAccount() { addNewAccount = false }

    suspend fun saveCookie(cookie: String): Boolean {
        val saved = repository.saveCookie(cookie, newAccount = addNewAccount)
        if (saved) addNewAccount = false
        return saved
    }

    fun isPlausibleCookie(cookie: String): Boolean = repository.isPlausibleCookie(cookie)

    class Factory(
        private val repository: WeiyunAccountRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(WeiyunAccountViewModel::class.java))
            return WeiyunAccountViewModel(repository) as T
        }
    }
}
