/*
 * LemonBox - A network drive share-link parser and high-speed downloader for Android.
 * Based on YunX (C) CYQawa, AGPL-3.0.
 */

package com.lemon.box.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lemon.box.R
import com.lemon.box.ui.SnackbarController
import com.lemon.box.ui.components.ScrollToTopButton
import com.lemon.box.ui.components.YunXLoading
import com.lemon.box.ui.items.MultiSelectAction
import com.lemon.box.ui.items.MultiSelectBar
import com.lemon.box.ui.resolve.BackToParentItem
import com.lemon.box.ui.resolve.CrumbBar
import com.lemon.box.ui.resolve.DownloadLinkDialog
import com.lemon.box.ui.resolve.ShareFileRow
import com.lemon.box.ui.theme.ListGroupGap
import com.lemon.box.ui.theme.effectsDefault
import com.lemon.box.ui.theme.effectsFast
import com.lemon.box.ui.theme.listGroupShape
import com.lemon.box.ui.theme.spatialDefault
import com.lemon.box.ui.theme.spatialFast
import com.lemon.box.ui.viewmodel.WeiyunCloudUiState
import com.lemon.box.ui.viewmodel.WeiyunCloudViewModel

/**
 * 腾讯微云个人盘浏览页（镜像蓝奏云浏览页）：
 * 目录浏览 + 下拉刷新 + 长按多选批量下载 + 文件操作菜单（下载/在线预览）+ 下载确认弹窗。
 *
 * 微云个人盘的分享/移动/重命名/删除当前 ViewModel 未开放，操作菜单里对应项留空实现；
 * 与下载相关的流程（取链 → 确认弹窗 → 入队 → 切到下载页）与蓝奏云一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeiyunCloudScreen(
    viewModel: WeiyunCloudViewModel,
    scrollBehavior: TopAppBarScrollBehavior,
    onExit: () -> Unit,
    onDownloadStarted: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    BackHandler {
        if (viewModel.multiSelectMode) {
            viewModel.exitMultiSelect()
        } else {
            val s = state
            if (s is WeiyunCloudUiState.Loaded && s.pathNames.isNotEmpty()) viewModel.back() else onExit()
        }
    }
    val listState = rememberLazyListState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val scrollPositions = remember { mutableStateMapOf<String, Int>() }
    // 已应用滚动位置的目录：从在线预览返回时这一项随保存态恢复，同目录不再强制回顶
    var appliedDirKey by rememberSaveable { mutableStateOf<String?>(null) }
    val loadedState = state as? WeiyunCloudUiState.Loaded
    val displayFiles = remember(loadedState?.files, searchQuery) {
        val files = loadedState?.files ?: emptyList()
        val q = searchQuery.trim()
        if (q.isEmpty()) files else files.filter { it.fname.contains(q, ignoreCase = true) }
    }
    val currentDirKey = remember(loadedState?.pathNames) {
        loadedState?.pathNames?.joinToString("/") ?: ""
    }
    var showActionSheet by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel.cloudMessage) {
        viewModel.cloudMessage?.let {
            SnackbarController.show(it)
            viewModel.consumeMessage()
        }
    }
    LaunchedEffect(viewModel.downloadTriggered) {
        if (viewModel.downloadTriggered > 0) {
            viewModel.consumeDownloadTriggered()
            onDownloadStarted()
        }
    }

    viewModel.downloadLink?.let { link ->
        DownloadLinkDialog(
            link = link,
            onDownload = { viewModel.startDownload() },
            onDismiss = { viewModel.dismissDownloadDialog() }
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn(effectsDefault()) togetherWith fadeOut(effectsFast()) },
            label = "weiyunCloudState"
        ) { s ->
            when (s) {
                is WeiyunCloudUiState.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { YunXLoading() }

                is WeiyunCloudUiState.Error -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = s.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = onExit) { Text(stringResource(R.string.csb_cloud_back)) }
                            TextButton(onClick = { viewModel.loadRoot() }) { Text(stringResource(R.string.csb_cloud_retry)) }
                        }
                    }
                }

                is WeiyunCloudUiState.Loaded -> Box(modifier = Modifier.fillMaxSize()) {
                    val loadedKey = remember(s.pathNames) { s.pathNames.joinToString("/") }
                    LaunchedEffect(loadedKey) {
                        // 切换目录才重置滚动；同目录的重组（如从预览页返回）交给 listState 自己的保存态恢复
                        if (appliedDirKey == loadedKey) return@LaunchedEffect
                        appliedDirKey = loadedKey
                        listState.scrollToItem(scrollPositions[loadedKey] ?: 0)
                    }
                    PullToRefreshBox(
                        isRefreshing = viewModel.refreshing,
                        onRefresh = { viewModel.refresh() },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .nestedScroll(scrollBehavior.nestedScrollConnection),
                            contentPadding = PaddingValues(
                                start = 16.dp, end = 16.dp, top = 16.dp,
                                bottom = if (viewModel.multiSelectMode) 96.dp else 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(ListGroupGap)
                        ) {
                            item {
                                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (viewModel.multiSelectMode) {
                                            IconButton(onClick = { viewModel.exitMultiSelect() }) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.ArrowBack,
                                                    contentDescription = stringResource(R.string.csb_cloud_cancel_select)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.csb_cloud_selected_count, viewModel.selected.size),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = if (viewModel.selected.size == displayFiles.size) {
                                                        stringResource(R.string.csb_cloud_all_selected)
                                                    } else {
                                                        stringResource(R.string.csb_cloud_select_more)
                                                    },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            TextButton(onClick = { viewModel.toggleSelectAll(displayFiles) }) {
                                                Text(
                                                    if (viewModel.selected.size == displayFiles.size) {
                                                        stringResource(R.string.csb_cloud_deselect_all)
                                                    } else {
                                                        stringResource(R.string.csb_cloud_select_all)
                                                    }
                                                )
                                            }
                                        } else {
                                            IconButton(onClick = onExit) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.ArrowBack,
                                                    contentDescription = stringResource(R.string.csb_cloud_back)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.csb_drive_name_weiyun),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (searchQuery.isBlank()) {
                                                        stringResource(R.string.csb_cloud_total_count, s.files.size)
                                                    } else {
                                                        stringResource(R.string.csb_cloud_match_count, displayFiles.size, s.files.size)
                                                    },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(onClick = { showSearch = !showSearch }) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Search,
                                                    contentDescription = if (showSearch) {
                                                        stringResource(R.string.csb_cloud_close_search)
                                                    } else {
                                                        stringResource(R.string.csb_cloud_search_files)
                                                    },
                                                    tint = if (showSearch) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    if (!viewModel.multiSelectMode) {
                                        CrumbBar(
                                            rootTitle = stringResource(R.string.csb_drive_name_weiyun),
                                            pathNames = s.pathNames,
                                            onNavigate = { level ->
                                                scrollPositions[currentDirKey] = listState.firstVisibleItemIndex
                                                viewModel.navigateToLevel(level)
                                            }
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = showSearch && !viewModel.multiSelectMode,
                                        enter = expandVertically(spatialDefault()) + fadeIn(effectsDefault()),
                                        exit = shrinkVertically(spatialFast()) + fadeOut(effectsFast())
                                    ) {
                                        Column {
                                            Spacer(modifier = Modifier.height(10.dp))
                                            OutlinedTextField(
                                                value = searchQuery,
                                                onValueChange = { searchQuery = it },
                                                modifier = Modifier.fillMaxWidth(),
                                                placeholder = { Text(stringResource(R.string.csb_cloud_search_placeholder)) },
                                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                                trailingIcon = {
                                                    if (searchQuery.isNotEmpty()) {
                                                        IconButton(onClick = { searchQuery = "" }) {
                                                            Icon(
                                                                Icons.Filled.Close,
                                                                contentDescription = stringResource(R.string.csb_cloud_clear_search)
                                                            )
                                                        }
                                                    }
                                                },
                                                singleLine = true,
                                                shape = MaterialTheme.shapes.large
                                            )
                                        }
                                    }
                                }
                            }

                            if (s.pathNames.isNotEmpty()) {
                                item {
                                    Column(modifier = Modifier.padding(bottom = 8.dp)) {
                                        BackToParentItem(onClick = {
                                            scrollPositions[currentDirKey] = listState.firstVisibleItemIndex
                                            viewModel.back()
                                        })
                                    }
                                }
                            }

                            if (displayFiles.isEmpty()) {
                                item {
                                    Text(
                                        text = if (s.files.isEmpty()) {
                                            stringResource(R.string.csb_cloud_empty_dir)
                                        } else {
                                            stringResource(R.string.csb_cloud_no_match, searchQuery.trim())
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            itemsIndexed(displayFiles, key = { _, f -> f.fid }) { index, file ->
                                ShareFileRow(
                                    file = file,
                                    shape = listGroupShape(index, displayFiles.size),
                                    onClick = {
                                        if (viewModel.multiSelectMode) {
                                            viewModel.toggleSelect(file)
                                        } else if (file.isdir) {
                                            scrollPositions[currentDirKey] = listState.firstVisibleItemIndex
                                            viewModel.openFolder(file)
                                        } else {
                                            viewModel.openActions(file)
                                            showActionSheet = true
                                        }
                                    },
                                    onMore = if (!viewModel.multiSelectMode && file.isdir) {
                                        {
                                            viewModel.openActions(file)
                                            showActionSheet = true
                                        }
                                    } else null,
                                    onLongClick = if (!viewModel.multiSelectMode) {
                                        { viewModel.enterMultiSelect(file) }
                                    } else null,
                                    selected = viewModel.selected.contains(file),
                                    showCheckbox = viewModel.multiSelectMode
                                )
                            }
                        }
                    }

                    ScrollToTopButton(
                        listState = listState,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = if (viewModel.multiSelectMode) 104.dp else 16.dp)
                    )

                    AnimatedVisibility(
                        visible = viewModel.multiSelectMode,
                        enter = slideInVertically(spatialDefault()) { it } + fadeIn(effectsDefault()),
                        exit = slideOutVertically(spatialFast()) { it } + fadeOut(effectsFast()),
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        MultiSelectBar(
                            busy = viewModel.isOperating,
                            count = viewModel.selected.size,
                            actions = listOf(
                                MultiSelectAction(
                                    stringResource(R.string.csb_action_download),
                                    Icons.Outlined.Download,
                                    MaterialTheme.colorScheme.primary
                                ) { viewModel.downloadSelected() }
                            )
                        )
                    }
                }
            }
        }
    }

    if (showActionSheet && viewModel.actionFile != null) {
        FileActionSheet(
            file = viewModel.actionFile!!,
            operating = viewModel.isOperating,
            onDownload = { viewModel.downloadFile() },
            onDownloadFolder = { viewModel.downloadFolder() },
            // 在线预览（图片）：取链成功后 ViewModel 清空 actionFile，弹窗随之消失；失败则留在弹窗里报错
            onPreview = { viewModel.openPreview() },
            // 微云个人盘暂未开放创建分享 / 重命名 / 删除：保留通用操作菜单，这几项为空实现
            onShare = { _, _, _ -> Unit },
            onRename = { Unit },
            onConfirmDelete = { Unit },
            onDismiss = {
                showActionSheet = false
                viewModel.dismissActions()
            },
            // 微云个人盘暂未开放移动，占位步骤只提供返回
            moveStep = { onBack, onDone ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.csb_move_no_subfolder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onBack) { Text(stringResource(R.string.csb_cloud_back)) }
                        TextButton(onClick = onDone) { Text(stringResource(R.string.csb_drive_done)) }
                    }
                }
            }
        )
    }

    if (viewModel.isOperating) {
        AlertDialog(
            onDismissRequest = { },
            confirmButton = { },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelDownload() }) {
                    Text(stringResource(R.string.csb_cloud_interrupt), color = MaterialTheme.colorScheme.error)
                }
            },
            title = { Text(stringResource(R.string.csb_cloud_processing_title)) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    YunXLoading(modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = viewModel.folderProgress ?: stringResource(R.string.csb_cloud_processing_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        )
    }
}
