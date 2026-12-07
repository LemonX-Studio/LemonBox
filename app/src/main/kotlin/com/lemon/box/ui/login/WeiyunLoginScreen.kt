/*
 * YunX (云析) - A network drive share-link parser and high-speed downloader for Android.
 * Copyright (C) 2026 CYQawa
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.lemon.box.ui.login

import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHost
import com.lemon.box.ui.SnackbarController
import com.lemon.box.ui.rememberGlobalSnackbarHostState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lemon.box.R
import com.lemon.box.data.network.WeiyunConstants
import com.lemon.box.ui.viewmodel.WeiyunAccountViewModel
import com.lemon.box.ui.components.YunXWavyLoading
import com.lemon.box.util.AppStrings
import com.lemon.box.util.DiagnosticLog
import kotlinx.coroutines.launch

/**
 * 微云登录入口：加载完整官网首页（跟其它网盘一样）。
 * ★ 用户实测：孤立的二维码页（user.weiyun.com/login/wx_redirect_url）扫码后回调链路在 WebView 里
 *   跳不回来、Cookie 落不全。改用完整网页，用户在网页里正常登录（微信/QQ 均可），
 *   登录态由网页自己走完整回调，Cookie 自然落到主域，再由自动检测/「保存」按钮读取。
 */
private const val WEIYUN_LOGIN_URL = "https://www.weiyun.com/disk"

/** 微云 Cookie 读取域名（扫码回调链路跨多个域，全部要抓） */
private const val WEIYUN_COOKIE_DOMAIN = "https://www.weiyun.com"
private const val WEIYUN_COOKIE_DOMAIN_USER = "https://user.weiyun.com"

/** 收集范围：微云主域/用户域/微信域（扫码在 open.weixin.qq.com 写 code），以及各 host-only 变体 */
private val WEIYUN_COOKIE_URLS = listOf(
    "https://www.weiyun.com",
    "https://user.weiyun.com",
    "https://.weiyun.com",
    "https://weiyun.com",
    "https://open.weixin.qq.com"
)

/** 合并微云各域 Cookie：微信扫码回调跨 open.weixin.qq.com → user.weiyun.com → www.weiyun.com */
private fun collectWeiyunCookie(): String {
    val cm = CookieManager.getInstance()
    val parts = linkedSetOf<String>()
    WEIYUN_COOKIE_URLS.forEach { url ->
        cm.getCookie(url).orEmpty().split(';').map { it.trim() }
            .filter { it.contains('=') }.forEach { kv ->
                val name = kv.substringBefore('=')
                // 同名 Cookie：非空值优先，后域覆盖前域
                val existing = parts.firstOrNull { it.substringBefore('=') == name }
                if (existing != null) {
                    if (existing.substringAfter('=', "").isBlank() && kv.substringAfter('=', "").isNotBlank()) {
                        parts.remove(existing); parts.add(kv)
                    }
                } else {
                    parts.add(kv)
                }
            }
    }
    return parts.joinToString("; ")
}

/** 诊断：只返回 Cookie 字段名列表（不返回值），供界面显示帮用户/开发者定位登录态 */
private fun weiyunCookieFieldNames(): String =
    collectWeiyunCookie().split(';').map { it.trim().substringBefore('=') }
        .filter { it.isNotBlank() }.distinct().joinToString(", ")

/**
 * 腾讯微云登录页：
 * - 顶部标题栏：返回按钮 + 手动输入 Cookie 图标 + 保存按钮（登录完成后点击，提取 Cookie 并校验保存）
 * - 主体：WebView 加载微云官网，由用户用 QQ / 微信扫码登录
 * - 自动登录检测：网页内登录完成后自动提取 Cookie 并登录（「保存」按钮保留作手动兜底）
 * - 进入页面时弹登录教程
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeiyunLoginScreen(
    viewModel: WeiyunAccountViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSaving by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    // WebView 加载失败信息（非空时显示错误+重试，避免白屏让用户以为没反应）
    var loadError by remember { mutableStateOf<String?>(null) }
    // 诊断：当前抓到的 Cookie 字段名（每 2 秒刷新，帮定位扫码后登录态落在哪）
    var cookieFields by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            cookieFields = weiyunCookieFieldNames()
            kotlinx.coroutines.delay(2000)
        }
    }

    // 手动输入 Cookie 弹窗状态
    var showCookieDialog by remember { mutableStateOf(false) }
    var cookieInput by remember { mutableStateOf("") }
    var isSavingManual by remember { mutableStateOf(false) }

    // 登录教程弹窗：进入页面即展示一次
    var showTutorial by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { showTutorial = true }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 微信扫码在 open.weixin.qq.com 域，回调写 user.weiyun.com 的 Cookie：
            // 允许第三方 Cookie，否则跨域登录态写不进来，自动检测永远抓不到
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            CookieManager.getInstance().setAcceptCookie(true)

            settings.setSupportZoom(true)          // 支持缩放
            settings.builtInZoomControls = true    // 启用内置缩放机制（双指缩放）
            settings.displayZoomControls = false   // 隐藏屏幕上的缩放按钮（只保留手势）

            settings.useWideViewPort = true        // 支持 viewport 标签
            settings.loadWithOverviewMode = true

            settings.userAgentString = WeiyunConstants.USER_AGENT
            settings.suppressRequestedWithHeader()
            webViewClient = object : DiagnosticWebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    DiagnosticLog.webview("page_started", url)
                    isLoading = true
                    loadError = null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    DiagnosticLog.webview("page_finished", url)
                    isLoading = false
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    // 只关心主文档加载失败（favicon/css 等子资源失败不弹错误）
                    if (request?.isForMainFrame == true) {
                        val msg = error?.description?.toString().orEmpty()
                        isLoading = false
                        loadError = "网页加载失败：$msg"
                    }
                }
            }
            webChromeClient = WebChromeClient()
            loadUrl(WEIYUN_LOGIN_URL)
        }
    }

    // 自动登录检测：网页内登录完成即自动保存。
    // ★ 微云扫码回调链路复杂、游客态也可能带 wyctoken，自动检测容易误判把页面关掉，
    //   所以这里要求「真正的登录态字段」（wy_uf + p_skey/openid/access_token）才尝试，
    //   且教程明确引导用户扫码后点右上角「保存」作为可靠路径。
    rememberWebLoginAutoDetect(
        sampleCredential = { collectWeiyunCookie() },
        isPlausible = { c ->
            // 放宽：出现任一登录态相关字段就尝试网络校验；真正的有效性由 saveCookie→fetchUserInfo 决定。
            // 之前要求 wy_uf 太严，微云微信扫码回调未必写这个字段，导致永远检测不到。
            listOf("p_skey=", "access_token=", "openid=", "wyctoken=", "wy_uf=",
                "weiyun_wx_openid=", "weiyun_qq_openid=", "wx_login_ticket=", "uid=", "uin=")
                .any { c.contains(it) }
        },
        validateAndSave = { viewModel.saveCookie(it) },
        isPaused = { isSaving || isSavingManual || showCookieDialog || showTutorial },
        onInFlightChange = { isSaving = it },
        onAutoSaved = onSaved
    )

    // 页面销毁时释放 WebView
    DisposableEffect(Unit) {
        onDispose { webView.destroy() }
    }

    // 系统返回键 → 返回主页（保存中禁用）
    BackHandler(enabled = !isSaving && !isSavingManual) { onBack() }

    // 全局 Snackbar 宿主
    val snackbarHostState = rememberGlobalSnackbarHostState()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lg_weiyun_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = { if (!isSaving && !isSavingManual) onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.lg_back))
                    }
                },
                actions = {
                    // 手动输入 Cookie
                    IconButton(
                        onClick = { if (!isSaving && !isSavingManual) showCookieDialog = true },
                        enabled = !isSaving && !isSavingManual
                    ) {
                        Icon(
                            Icons.Outlined.ContentPaste,
                            contentDescription = stringResource(R.string.lg_manual_cookie),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                isSaving = true
                                val cookie = collectWeiyunCookie()
                                val saved = viewModel.saveCookie(cookie)
                                isSaving = false
                                if (saved) {
                                    SnackbarController.show(AppStrings.get(R.string.lg_login_success))
                                    onSaved()
                                } else {
                                    SnackbarController.show(AppStrings.get(R.string.lg_no_login_state))
                                }
                            }
                        },
                        enabled = !isSaving && !isSavingManual
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(stringResource(R.string.lg_save))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize()
            )
            // 加载失败时覆盖提示（避免白屏无反馈），提供重试与「用浏览器打开」兜底
            if (loadError != null) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(loadError.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(onClick = {
                            loadError = null
                            isLoading = true
                            webView.reload()
                        }) { Text(stringResource(R.string.csb_cloud_retry)) }
                        Spacer(modifier = Modifier.height(12.dp))
                        TextButton(onClick = {
                            runCatching {
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(WEIYUN_LOGIN_URL)
                                )
                                context.startActivity(intent)
                            }
                        }) { Text("用浏览器打开登录（推荐）") }
                    }
                }
            }
            // 诊断条：显示当前抓到的 Cookie 字段名（不显示值），扫码后可截图反馈
            if (cookieFields.isNotBlank()) {
                androidx.compose.material3.Surface(
                    modifier = Modifier
                        .align(androidx.compose.ui.Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = "检测到: $cookieFields",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp),
                        maxLines = 2
                    )
                }
            }
            if (isLoading && loadError == null) {
                YunXWavyLoading(modifier = Modifier.fillMaxWidth())
            }
        }
    }

    // 登录教程弹窗
    if (showTutorial) {
        AlertDialog(
            onDismissRequest = { showTutorial = false },
            icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
            title = { Text(stringResource(R.string.lg_login_tutorial)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "请使用 QQ 或微信扫码登录微云，登录后点击右上角保存",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showTutorial = false }) { Text(stringResource(R.string.lg_got_it)) }
            }
        )
    }

    // 手动输入 Cookie 弹窗
    if (showCookieDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSavingManual) showCookieDialog = false },
            title = { Text(stringResource(R.string.lg_manual_cookie)) },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.lg_cookie_howto, "微云"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cookieInput,
                        onValueChange = { cookieInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.lg_paste_cookie_hint)) },
                        minLines = 4,
                        maxLines = 8
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            isSavingManual = true
                            val saved = viewModel.saveCookie(cookieInput.trim())
                            isSavingManual = false
                            if (saved) {
                                SnackbarController.show(AppStrings.get(R.string.lg_login_success))
                                showCookieDialog = false
                                onSaved()
                            } else {
                                SnackbarController.show(AppStrings.get(R.string.lg_cookie_invalid_expired))
                            }
                        }
                    },
                    enabled = cookieInput.isNotBlank() && !isSavingManual
                ) {
                    if (isSavingManual) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(stringResource(R.string.lg_save))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (!isSavingManual) showCookieDialog = false },
                    enabled = !isSavingManual
                ) { Text(stringResource(R.string.lg_cancel)) }
            }
        )
    }
}
