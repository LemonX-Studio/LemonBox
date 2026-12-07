/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */
package com.lemon.box.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lemon.box.R
import com.lemon.box.data.download.DownloadManager
import com.lemon.box.data.download.DownloadPlatform
import com.lemon.box.data.network.WeiyunConstants
import com.lemon.box.data.network.WeiyunPersonalApi
import com.lemon.box.data.network.model.DownloadLink
import com.lemon.box.data.network.model.ShareFile
import com.lemon.box.data.repository.WeiyunAccountRepository
import com.lemon.box.ui.preview.CloudPreview
import com.lemon.box.util.AppStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 腾讯微云浏览 UI 状态（根目录 dirKey 由 fetchUserInfo().mainDirKey 动态取得）。 */
sealed interface WeiyunCloudUiState {
    data object Loading : WeiyunCloudUiState
    data class Loaded(
        val files: List<ShareFile>,
        val pathNames: List<String>,
        val dirKey: String
    ) : WeiyunCloudUiState
    data class Error(val message: String) : WeiyunCloudUiState
}

/** 平台专属登录提示无通用 R.string，按约定用 Weiyun 硬编码占位，避免新增字符串资源。 */
private const val WEIYUN_LOGIN_REQUIRED = "请先登录腾讯微云"

/**
 * 腾讯微云个人盘浏览 ViewModel（镜像蓝奏云浏览）：
 * 目录浏览 + 下拉刷新 + 下载确认弹窗 + 长按多选批量下载 + 在线预览。
 * 认证走账号 Cookie（QQ: p_skey / 微信: openid + access_token）；
 * 目录用 dirKey（根 = fetchUserInfo().mainDirKey，子目录 = file.fid）。
 */
class WeiyunCloudViewModel(
    private val api: WeiyunPersonalApi,
    private val accountRepository: WeiyunAccountRepository,
    private val downloadManager: DownloadManager,
    private val loginState: Flow<Boolean>
) : ViewModel() {

    private val _uiState = MutableStateFlow<WeiyunCloudUiState>(WeiyunCloudUiState.Loading)
    val uiState: StateFlow<WeiyunCloudUiState> = _uiState.asStateFlow()

    /** 当前操作的文件（更多按钮弹出操作菜单） */
    var actionFile by mutableStateOf<ShareFile?>(null)
        private set

    /** 操作结果消息（Toast） */
    var cloudMessage by mutableStateOf<String?>(null)
        private set

    /** 操作执行中（防止重复点击） */
    var isOperating by mutableStateOf(false)
        private set

    /** 文件夹下载/批量下载进度提示；null 不显示 */
    var folderProgress by mutableStateOf<String?>(null)
        private set

    /** 下载中断请求（UI 点「中断」置 true，下载循环检查后停止剩余项） */
    private var downloadCancelRequested = false

    /** 下拉刷新中（不切换 Loading 遮罩，保持列表显示） */
    var refreshing by mutableStateOf(false)
        private set

    /** 下载入队事件计数（UI 监听后切换到下载页） */
    var downloadTriggered by mutableStateOf(0)
        private set

    /** 下载直链（弹窗展示，长按可复制） */
    var downloadLink by mutableStateOf<DownloadLink?>(null)
        private set

    /** 与 downloadLink 配套的入队参数（弹窗确认后直接入队） */
    private var pendingDownload: PendingDownload? = null

    /** 目录 dirKey 栈（不含根目录） */
    private val dirStack = ArrayDeque<String>()
    /** 目录名栈（与 dirStack 一一对应） */
    private val nameStack = ArrayDeque<String>()

    /** 多选模式（长按进入） */
    var multiSelectMode by mutableStateOf(false)
        private set
    private val _selected = mutableStateListOf<ShareFile>()
    val selected: List<ShareFile> get() = _selected

    init {
        loadRoot()
        // 登录态变化后自动重载（照抄 Lanzou：drop(1) 跳过创建时快照，distinctUntilChanged 过滤重复值）
        viewModelScope.launch {
            loginState.drop(1).distinctUntilChanged().collect { loggedIn ->
                if (loggedIn) loadRoot()
            }
        }
    }

    private suspend fun currentCookie(): String {
        val acc = accountRepository.getAccount()
            ?: throw IllegalStateException(WEIYUN_LOGIN_REQUIRED)
        return acc.cookie
    }

    /**
     * 微云直链在 *.weiyun.com CDN，校验 Referer；大文件服务端下发的 FTN5K 放在 [DownloadLink.guestCookie]。
     * 与解析页 ResolveViewModel 的微云下载请求头保持一致。
     */
    private fun downloadHeaders(link: DownloadLink): Map<String, String> = buildMap {
        put("User-Agent", WeiyunConstants.USER_AGENT)
        put("Referer", "${WeiyunConstants.BASE_URL}/")
        if (link.guestCookie.isNotBlank()) put("Cookie", link.guestCookie)
    }

    // ---------- 目录浏览 ----------

    fun loadRoot() {
        dirStack.clear()
        nameStack.clear()
        // dirKey = null 表示先取账号信息拿到根目录 key
        load(null, emptyList())
    }

    fun openFolder(file: ShareFile) {
        dirStack.addLast(file.fid)
        nameStack.addLast(file.fname)
        load(file.fid, nameStack.toList())
    }

    fun back() {
        if (nameStack.isEmpty()) {
            loadRoot()
            return
        }
        dirStack.removeLast()
        nameStack.removeLast()
        load(dirStack.lastOrNull(), nameStack.toList())
    }

    fun navigateToLevel(level: Int) {
        while (nameStack.size > level) {
            dirStack.removeLast()
            nameStack.removeLast()
        }
        load(dirStack.lastOrNull(), nameStack.toList())
    }

    // ---------- 多选 ----------

    fun enterMultiSelect(file: ShareFile) {
        multiSelectMode = true
        _selected.clear()
        _selected.add(file)
    }

    fun toggleSelect(file: ShareFile) {
        if (_selected.contains(file)) _selected.remove(file) else _selected.add(file)
    }

    fun toggleSelectAll(files: List<ShareFile>) {
        if (_selected.size == files.size) _selected.clear()
        else {
            _selected.clear()
            _selected.addAll(files)
        }
    }

    fun exitMultiSelect() {
        multiSelectMode = false
        _selected.clear()
    }

    fun openActions(file: ShareFile) {
        actionFile = file
    }

    fun dismissActions() {
        actionFile = null
    }

    fun consumeMessage() {
        cloudMessage = null
    }

    fun consumeDownloadTriggered() {
        downloadTriggered = 0
    }

    fun cancelDownload() {
        downloadCancelRequested = true
    }

    // ---------- 下载 ----------

    /** 下载当前操作文件（操作菜单入口） */
    fun downloadFile() {
        actionFile?.let { downloadFile(it) }
    }

    /** 下载指定文件：取直链 → 弹下载确认弹窗（确认后由 [startDownload] 入队） */
    fun downloadFile(file: ShareFile) {
        viewModelScope.launch {
            isOperating = true
            try {
                val cookie = currentCookie()
                val link = api.getDownloadLink(cookie, file)
                pendingDownload = PendingDownload(
                    url = link.downloadUrl,
                    fileName = file.fname.ifBlank { link.filename },
                    size = link.size,
                    headers = downloadHeaders(link)
                )
                downloadLink = link
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_download_failed)
            } finally {
                isOperating = false
            }
        }
    }

    /** 递归收集文件夹内所有文件（保持目录结构） */
    private suspend fun collectFolderFiles(
        cookie: String,
        folder: ShareFile,
        prefix: String,
        out: MutableList<Pair<ShareFile, String>>,
        depth: Int
    ) {
        if (depth > 12) return
        val list = runCatching { api.listFiles(cookie, folder.fid) }.getOrDefault(emptyList())
        list.forEach { child ->
            if (child.isdir) {
                collectFolderFiles(cookie, child, "$prefix/${child.fname}", out, depth + 1)
            } else {
                out.add(child to "$prefix/${child.fname}")
            }
        }
    }

    /** 下载整个文件夹：递归收集后逐个取直链入队 */
    fun downloadFolder() {
        val folder = actionFile ?: return
        if (!folder.isdir) return
        viewModelScope.launch {
            isOperating = true
            folderProgress = AppStrings.get(R.string.vc_collecting_files)
            downloadCancelRequested = false
            try {
                val cookie = currentCookie()
                val tasks = mutableListOf<Pair<ShareFile, String>>()
                collectFolderFiles(cookie, folder, folder.fname, tasks, 0)
                if (tasks.isEmpty()) {
                    cloudMessage = AppStrings.get(R.string.vc_folder_empty)
                    actionFile = null
                    return@launch
                }
                var okCount = 0
                tasks.forEachIndexed { index, (file, relPath) ->
                    if (downloadCancelRequested) return@forEachIndexed
                    folderProgress = AppStrings.get(R.string.vc_adding_download_progress, index + 1, tasks.size)
                    runCatching {
                        val link = api.getDownloadLink(cookie, file)
                        downloadManager.enqueue(
                            url = link.downloadUrl,
                            fileName = relPath,
                            size = link.size,
                            platform = DownloadPlatform.WEIYUN,
                            headers = downloadHeaders(link)
                        )
                        okCount++
                    }
                }
                if (downloadCancelRequested) {
                    cloudMessage = AppStrings.get(R.string.vc_download_interrupted)
                    actionFile = null
                    return@launch
                }
                cloudMessage = AppStrings.get(R.string.vc_download_added, okCount)
                actionFile = null
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_download_folder_failed)
            } finally {
                isOperating = false
                folderProgress = null
                downloadCancelRequested = false
            }
        }
    }

    /** 批量下载：文件直接入队，文件夹递归展开（保持目录结构） */
    fun downloadSelected() {
        val files = _selected.toList()
        if (files.isEmpty()) return
        viewModelScope.launch {
            isOperating = true
            folderProgress = AppStrings.get(R.string.vc_collecting_files)
            downloadCancelRequested = false
            try {
                val cookie = currentCookie()
                val tasks = mutableListOf<Pair<ShareFile, String>>()
                files.forEach { file ->
                    if (file.isdir) {
                        collectFolderFiles(cookie, file, file.fname, tasks, 0)
                    } else {
                        tasks.add(file to file.fname)
                    }
                }
                if (tasks.isEmpty()) {
                    cloudMessage = AppStrings.get(R.string.vc_selected_folder_empty)
                    exitMultiSelect()
                    return@launch
                }
                var okCount = 0
                tasks.forEachIndexed { index, (file, relPath) ->
                    if (downloadCancelRequested) return@forEachIndexed
                    folderProgress = AppStrings.get(R.string.vc_adding_download_progress, index + 1, tasks.size)
                    runCatching {
                        val link = api.getDownloadLink(cookie, file)
                        downloadManager.enqueue(
                            url = link.downloadUrl,
                            fileName = relPath,
                            size = link.size,
                            platform = DownloadPlatform.WEIYUN,
                            headers = downloadHeaders(link)
                        )
                        okCount++
                    }
                }
                if (downloadCancelRequested) {
                    cloudMessage = AppStrings.get(R.string.vc_batch_download_interrupted)
                    exitMultiSelect()
                    return@launch
                }
                cloudMessage = AppStrings.get(R.string.vc_download_added, okCount)
                exitMultiSelect()
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_batch_download_failed)
            } finally {
                isOperating = false
                folderProgress = null
                downloadCancelRequested = false
            }
        }
    }

    /** 下载弹窗确认：用已生成的直链入队 */
    fun startDownload() {
        val pd = pendingDownload ?: return
        downloadLink = null
        pendingDownload = null
        viewModelScope.launch {
            isOperating = true
            try {
                downloadManager.enqueue(
                    url = pd.url,
                    fileName = pd.fileName,
                    size = pd.size,
                    platform = DownloadPlatform.WEIYUN,
                    headers = pd.headers
                )
                cloudMessage = AppStrings.get(R.string.vc_download_added_named, pd.fileName)
                actionFile = null
                downloadTriggered++
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_download_failed)
            } finally {
                isOperating = false
            }
        }
    }

    /** 关闭下载弹窗（放弃下载） */
    fun dismissDownloadDialog() {
        downloadLink = null
        pendingDownload = null
    }

    /** 在线预览：与下载取同一条直链、同一份请求头，只是不弹下载确认弹窗 */
    fun openPreview() {
        val file = actionFile ?: return
        if (!CloudPreview.canPreview(file)) return
        viewModelScope.launch {
            isOperating = true
            try {
                val cookie = currentCookie()
                val link = api.getDownloadLink(cookie, file)
                // 先清 actionFile 再开预览：关掉预览时文件操作弹窗不会重新弹出
                actionFile = null
                CloudPreview.open(file, link.downloadUrl, downloadHeaders(link), isHls = link.isHls)
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_preview_failed)
            } finally {
                isOperating = false
            }
        }
    }

    // ---------- 内部 ----------

    fun refresh() {
        val current = uiState.value
        if (current !is WeiyunCloudUiState.Loaded) {
            loadRoot()
            return
        }
        refreshing = true
        viewModelScope.launch {
            try {
                val cookie = currentCookie()
                val files = api.listFiles(cookie, current.dirKey)
                _uiState.value = WeiyunCloudUiState.Loaded(files, current.pathNames, current.dirKey)
            } catch (e: Exception) {
                cloudMessage = e.message ?: AppStrings.get(R.string.vc_refresh_failed)
            } finally {
                refreshing = false
            }
        }
    }

    private fun reloadCurrent() {
        val current = uiState.value
        if (current is WeiyunCloudUiState.Loaded) {
            load(current.dirKey, current.pathNames)
        } else {
            loadRoot()
        }
    }

    /** dirKey 为 null 时先取用户信息解析根目录 key */
    private fun load(dirKey: String?, pathNames: List<String>) {
        _uiState.value = WeiyunCloudUiState.Loading
        viewModelScope.launch {
            try {
                val cookie = currentCookie()
                val key = dirKey ?: api.fetchUserInfo(cookie).mainDirKey
                if (key.isBlank()) throw IllegalStateException("微云根目录 key 为空")
                val files = api.listFiles(cookie, key)
                _uiState.value = WeiyunCloudUiState.Loaded(files, pathNames, key)
            } catch (e: Exception) {
                _uiState.value = WeiyunCloudUiState.Error(e.message ?: AppStrings.get(R.string.vc_load_failed))
            }
        }
    }

    class Factory(
        private val api: WeiyunPersonalApi,
        private val accountRepository: WeiyunAccountRepository,
        private val downloadManager: DownloadManager,
        private val loginState: Flow<Boolean>
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            WeiyunCloudViewModel(api, accountRepository, downloadManager, loginState) as T
    }
}
