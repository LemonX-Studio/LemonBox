/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 腾讯微云登录凭证：个人盘需要 Cookie（QQ 登录后含 p_skey 等 / 微信登录后含 openid/access_token）。
 * 登录入口 https://www.weiyun.com/disk，经由 WebView 登录后提取 Cookie。
 */
@Entity(tableName = "weiyun_account")
data class WeiyunAccountEntity(
    @PrimaryKey
    override val id: String = "weiyun",
    val cookie: String = "",
    override val nickname: String = "",
    override val updatedAt: Long = System.currentTimeMillis(),
    override val isPrimary: Boolean = false,
    override val remark: String = ""
) : MultiAccountEntity
