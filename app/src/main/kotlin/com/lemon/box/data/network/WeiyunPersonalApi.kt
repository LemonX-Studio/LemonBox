/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.data.network

import com.lemon.box.data.network.model.DownloadLink
import com.lemon.box.data.network.model.ShareFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * 腾讯微云「登录态个人盘」API。
 *
 * 与 [WeiyunApi]（匿名分享解析）不同，这里用账号 Cookie 调 weiyunQdisk / weiyunQdiskClient
 * 协议，实现「看自己网盘文件 → 下载」。请求签名口径来自 weiyun-sdk-go：
 * - token_info 由 Cookie 推导（QQ: p_skey；微信: openid/access_token）；
 * - req_header/req_body 两层字符串化 JSON；
 * - g_tk = wyctoken cookie 值。
 */
class WeiyunPersonalApi(
    private val clientProvider: () -> OkHttpClient = { HttpClients.apiClient() }
) {
    private val client get() = clientProvider()
    private val jsonMediaType = "application/json;charset=UTF-8".toMediaType()
    private val seqCounter = AtomicInteger(0)
    /** 文件 lib_id 缓存：列目录时记录，取链时补齐（微云大文件必需，进程内有效） */
    private val libIdCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** 微云账号信息（根目录 dirKey） */
    data class UserInfo(val nickName: String, val mainDirKey: String, val usedSpace: Long, val totalSpace: Long)

    /** 校验 Cookie 并取用户信息（登录页保存时用） */
    suspend fun fetchUserInfo(cookie: String): UserInfo = withContext(Dispatchers.IO) {
        val body = call("weiyunQdiskClient", "DiskUserInfoGet", CMD_USER_INFO, JSONObject().apply {
            put("is_get_upload_flow_flag", false)
            put("is_get_high_speed_flow_info", false)
        }, cookie)
        UserInfo(
            nickName = body.optString("nick_name").ifBlank { "微云用户" },
            mainDirKey = body.optString("main_dir_key"),
            usedSpace = body.optLong("used_space"),
            totalSpace = body.optLong("total_space")
        )
    }

    /** 列目录：dirKey = 根目录 main_dir_key 或子目录 dir_key */
    suspend fun listFiles(cookie: String, dirKey: String): List<ShareFile> = withContext(Dispatchers.IO) {
        val out = mutableListOf<ShareFile>()
        var start = 0
        while (true) {
            val body = call("weiyunQdisk", "DiskDirList", CMD_DIR_LIST, JSONObject().apply {
                put("dir_key", dirKey)
                put("start", start)
                put("count", PAGE_LIMIT)
                put("sort_field", 2)
                put("reverse_order", false)
                put("get_type", 0)
                put("get_abstract_url", false)
                put("get_dir_detail_info", false)
            }, cookie)
            val dirs = body.optJSONArray("dir_list") ?: org.json.JSONArray()
            val files = body.optJSONArray("file_list") ?: org.json.JSONArray()
            for (i in 0 until dirs.length()) {
                dirs.optJSONObject(i)?.let { o ->
                    val key = o.optString("dir_key").ifBlank { o.optString("key") }
                    out.add(ShareFile(
                        fid = key,
                        fname = o.optString("dir_name").ifBlank { o.optString("name") },
                        fsize = 0,
                        isdir = true,
                        pdirFid = dirKey,
                        fidToken = "",
                        modifyTime = o.optLong("dir_mtime").toString()
                    ))
                }
            }
            for (i in 0 until files.length()) {
                files.optJSONObject(i)?.let { o ->
                    val fid = o.optString("file_id")
                    val libId = o.optInt("lib_id", 0)
                    if (libId > 0) libIdCache[fid] = libId
                    out.add(ShareFile(
                        fid = fid,
                        fname = o.optString("file_name").ifBlank { o.optString("filename") },
                        fsize = o.optLong("file_size"),
                        isdir = false,
                        pdirFid = o.optString("pdir_key").ifBlank { dirKey },
                        fidToken = "",
                        modifyTime = o.optLong("file_mtime").toString()
                    ))
                }
            }
            start += dirs.length() + files.length()
            val finished = body.optBoolean("finish_flag", false) ||
                (dirs.length() + files.length() == 0) ||
                (dirs.length() + files.length() < PAGE_LIMIT)
            if (finished) break
        }
        out
    }

    /** 取登录态文件下载直链（cmd 2402） */
    suspend fun getDownloadLink(cookie: String, file: ShareFile): DownloadLink = withContext(Dispatchers.IO) {
        val fileItem = JSONObject().apply {
            put("file_id", file.fid)
            put("pdir_key", file.pdirFid)
            put("file_name", file.fname)
            put("file_size", file.fsize)
            libIdCache[file.fid]?.let { if (it > 0) put("lib_id", it) }
        }
        val body = call("weiyunQdiskClient", "DiskFileBatchDownload", CMD_BATCH_DOWNLOAD, JSONObject().apply {
            put("file_list", org.json.JSONArray().put(fileItem))
            put("download_type", 0)
        }, cookie)
        val arr = body.optJSONArray("file_list") ?: org.json.JSONArray()
        val item = arr.optJSONObject(0) ?: throw IllegalStateException("微云未返回下载地址")
        val url = item.optString("https_download_url").ifBlank { item.optString("download_url") }
        if (url.isBlank()) throw IllegalStateException("微云未返回下载地址，请确认文件可下载")
        val cookieName = item.optString("cookie_name")
        val cookieValue = item.optString("cookie_value")
        val guestCookie = if (cookieName.isNotBlank() && cookieValue.isNotBlank()) "$cookieName=$cookieValue" else ""
        DownloadLink(
            fid = file.fid,
            filename = file.fname,
            downloadUrl = url,
            size = if (item.optLong("file_size") > 0) item.optLong("file_size") else file.fsize,
            guestCookie = guestCookie
        )
    }

    // ---------------- 内部：请求签名 ----------------

    private fun call(protocol: String, name: String, cmd: Int, payload: JSONObject, cookie: String): JSONObject {
        val tokenInfo = parseTokenInfo(cookie)
        // g_tk 候选：wyctoken（SDK 口径）/ TOK（实测微信登录下发）/ uin 兜底（部分接口用）
        val gtk = cookieValue(cookie, "wyctoken")
            .ifBlank { cookieValue(cookie, "TOK") }
            .ifBlank { cookieValue(cookie, "g_tk") }
        val seq = (System.currentTimeMillis() / 1000).toInt() + seqCounter.incrementAndGet() * 7
        val reqHeader = JSONObject().apply {
            put("seq", seq)
            put("type", 1)
            put("cmd", cmd)
            put("appid", 30013)
            put("version", 3)
            put("major_version", 3)
            put("minor_version", 3)
            put("fix_version", 3)
            // wx_openid 用 weiyun_wx_openid（OpenID 类型时 token_info 里没有 openid 字段）
            put("wx_openid", cookieValue(cookie, "weiyun_wx_openid").ifBlank { tokenInfo.optString("openid") })
            put("qq_openid", cookieValue(cookie, "weiyun_qq_openid"))
            put("user_flag", tokenInfo.optInt("token_type"))
            put("env_id", tokenInfo.optString("env_id"))
        }
        val reqBody = JSONObject().apply {
            put("ReqMsg_body", JSONObject().apply {
                put("ext_req_head", JSONObject().apply {
                    put("token_info", tokenInfo)
                    put("language_info", JSONObject().put("language_type", 2052))
                })
                put(".weiyun.$name" + "MsgReq_body", payload)
            })
        }
        val envelope = JSONObject().apply {
            put("req_header", reqHeader.toString())
            put("req_body", reqBody.toString())
        }
        val url = "https://www.weiyun.com/webapp/json/$protocol/$name" +
            "?g_tk=$gtk&r=${Math.random()}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", WeiyunConstants.USER_AGENT)
            .header("Referer", "https://www.weiyun.com/disk")
            .header("Origin", "https://www.weiyun.com")
            .header("Content-Type", "application/json")
            .header("Cookie", cookie)
            .post(envelope.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("微云接口 $name 失败：HTTP ${resp.code}")
            val text = resp.body?.string().orEmpty()
            val root = runCatching { JSONObject(text) }
                .getOrElse { throw IllegalStateException("微云接口 $name 返回非 JSON：${text.take(120)}") }
            val header = root.optJSONObject("data")?.optJSONObject("rsp_header")
                ?: throw IllegalStateException("微云接口 $name 缺少 rsp_header")
            val retcode = header.optInt("retcode", -1)
            if (retcode != 0) {
                if (retcode == 403 || cookie.contains("cookie expired")) throw IllegalStateException("微云登录已失效，请重新登录")
                throw IllegalStateException("微云 $name 返回错误：$retcode ${header.optString("retmsg")}")
            }
            return root.optJSONObject("data")?.optJSONObject("rsp_body")
                ?.optJSONObject("RspMsg_body")?.optJSONObject("weiyun.${name}MsgRsp_body")
                ?: root.optJSONObject("data")?.optJSONObject("rsp_body")
                ?.optJSONObject("RspMsg_body") ?: JSONObject()
        }
    }

    /**
     * 从 Cookie 推导 token_info —— 对齐 weiyun-sdk-go 的 LoginType()/ParseTokenInfo()。
     * ★ 实测（2026-12-06）：微信扫码登录下发的字段是 weiyun_wx_openid / weiyun_wx_access_token，
     *   且 wy_uf=2 + weiyun_wx_openid 存在时属于「微信 OpenID」类型：
     *   token_type=3 / login_key_type=1540，**不需要 openid/access_token 字段**（SDK 就是这样）。
     *   之前把 wy_uf≠1 当成 QQ 登录，鉴权必失败。
     */
    private fun parseTokenInfo(cookie: String): JSONObject = JSONObject().apply {
        val wyUf = cookieValue(cookie, "wy_uf")
        val wxOpenId = cookieValue(cookie, "weiyun_wx_openid")
        val qqOpenId = cookieValue(cookie, "weiyun_qq_openid")
        when {
            // 微信 OpenID 类型（wy_uf=2 + weiyun_wx_openid）
            wyUf == "2" && wxOpenId.isNotBlank() -> {
                put("token_type", 3)
                put("login_key_type", 1540)
            }
            // QQ OpenID 类型（wy_uf=2 + weiyun_qq_openid）
            wyUf == "2" && qqOpenId.isNotBlank() -> {
                put("token_type", 3)
                put("login_key_type", 1540)
            }
            // 微信登录（wy_uf=1）：新字段 weiyun_wx_* 优先，兼容旧 openid/access_token
            wyUf == "1" -> {
                val openid = cookieValue(cookie, "weiyun_wx_openid").ifBlank { cookieValue(cookie, "openid") }
                val token = cookieValue(cookie, "weiyun_wx_access_token").ifBlank { cookieValue(cookie, "access_token") }
                put("token_type", 1)
                put("openid", openid)
                put("open_appid", cookieValue(cookie, "weiyun_wx_appid").ifBlank { cookieValue(cookie, "wy_appid") })
                put("access_token", token)
                put("login_key_type", 192)
                put("login_key_value", token)
            }
            // QQ 登录（wy_uf=0/空）
            else -> {
                put("token_type", 0)
                put("login_key_type", 27)
                put("login_key_value", cookieValue(cookie, "p_skey"))
                put("openid", "")
            }
        }
    }

    private fun cookieValue(cookie: String, name: String): String =
        cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=') ?: ""

    companion object {
        const val CMD_USER_INFO = 2201
        const val CMD_DIR_LIST = 2208
        const val CMD_BATCH_DOWNLOAD = 2402
        const val PAGE_LIMIT = 500
    }
}
