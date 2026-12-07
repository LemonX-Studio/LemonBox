/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.data.repository

import com.lemon.box.data.db.WeiyunAccountDao
import com.lemon.box.data.db.WeiyunAccountEntity
import com.lemon.box.data.db.resolveAccountSlot
import com.lemon.box.data.download.DownloadPlatform
import com.lemon.box.data.network.WeiyunPersonalApi
import kotlinx.coroutines.flow.Flow

/**
 * 腾讯微云账号仓库：WebView 扫码登录（QQ/微信）后提取 Cookie，校验可取得用户信息后落库。
 */
class WeiyunAccountRepository(
    private val dao: WeiyunAccountDao,
    private val api: WeiyunPersonalApi
) {
    fun observeAccount(): Flow<WeiyunAccountEntity?> = dao.observeAccount()

    suspend fun getAccount(): WeiyunAccountEntity? = dao.getAccount()

    suspend fun allCredentials(): List<String> =
        dao.getAccounts().map { it.cookie }.filter { it.isNotBlank() }

    /**
     * 保存 Cookie：只靠「真实登录字段」判定，不再调 fetchUserInfo 校验。
     * ★ 原因（2026-12-07 用户实测）：微信扫码后 Cookie 里已有完整登录态
     *   （weiyun_wx_access_token / weiyun_wx_openid / wy_uf 等），但 DiskUserInfoGet 对
     *   微信 OpenID 类型（token_type=3）返回结构不同，校验接口误判失败 → 明明登录了却"保存不了"。
     *   这里改为：见到真实登录凭证就落库；有效性由后续列目录实际请求兜底（失败时提示重新登录）。
     */
    suspend fun saveCookie(cookie: String, newAccount: Boolean = false): Boolean {
        val c = cookie.trim()
        if (c.isBlank()) return false
        // 必须有真实登录凭证（不是游客态的 wyctoken/TOK 临时字段）
        val hasRealLogin =
            (c.contains("weiyun_wx_access_token=") && c.contains("weiyun_wx_openid=")) ||
                (c.contains("wy_uf=") && c.contains("p_skey=")) ||
                (c.contains("access_token=") && c.contains("openid="))
        if (!hasRealLogin) return false
        // 昵称：能取到就用，取不到用占位（不影响保存成功）
        val nickname = runCatching { api.fetchUserInfo(c).nickName }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "微云用户" } ?: "微云账号"
        val slot = resolveAccountSlot(DownloadPlatform.WEIYUN, dao.getAccount(), newAccount)
        dao.upsert(
            WeiyunAccountEntity(
                id = slot.id,
                cookie = c,
                nickname = nickname,
                isPrimary = slot.isPrimary,
                remark = slot.remark
            )
        )
        return true
    }

    /** 校验当前 Cookie 是否仍有效（失效只删这一个账号） */
    suspend fun validate(): Boolean {
        val acc = dao.getAccount() ?: return false
        val ok = runCatching { api.fetchUserInfo(acc.cookie) }.getOrNull() != null
        if (!ok) dao.deleteById(acc.id)
        return ok
    }

    /**
     * Cookie 最小合法性（供登录页自动检测快速预判，不发网络请求）。
     * ★ 放宽判定：微信扫码回调链路长，Cookie 字段在不同阶段可能不全；这里只做「有登录态迹象」的粗判，
     *   真正有效性由 saveCookie → fetchUserInfo 网络校验兜底，绝不因为预判太严而漏掉真实登录。
     */
    fun isPlausibleCookie(cookie: String): Boolean {
        if (cookie.isBlank() || cookie.length < 20) return false
        // 任一登录态关键字段出现即认为可能已登录
        return listOf("wy_uf=", "p_skey=", "access_token=", "openid=", "wyctoken=", "weiyun_wx_openid=", "weiyun_qq_openid=")
            .any { cookie.contains(it) }
    }
}
