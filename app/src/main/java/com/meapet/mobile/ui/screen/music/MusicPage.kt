/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.ui.screen.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.meapet.mobile.R
import com.meapet.mobile.music.MusicEntry
import com.meapet.mobile.music.MusicNotice
import com.meapet.mobile.music.MusicPlayMode
import com.meapet.mobile.music.MusicCoverThumbnails
import com.meapet.mobile.music.MusicEntryCover
import com.meapet.mobile.music.CoverPlaceholder
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.MusicSlot
import com.meapet.mobile.viewmodel.MusicViewModel
import androidx.media3.ui.compose.material3.buttons.NextButton
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import androidx.media3.ui.compose.material3.buttons.PreviousButton
import androidx.media3.ui.compose.material3.buttons.SeekBackButton
import androidx.media3.ui.compose.material3.buttons.SeekForwardButton
import androidx.media3.ui.compose.material3.indicator.DurationText
import androidx.media3.ui.compose.material3.indicator.PositionText
import androidx.media3.ui.compose.material3.indicator.ProgressSlider

/**
 * 专门的音乐页（music-player 提案「界面结构」节的落地）。
 *
 * 三段式（人 2026-12-21 建议的字面）：上面是歌单选择、中间是歌列表、下面是简单的播放控制；
 * 顶栏另挂全库搜索。各区的归属按人裁 2026-12-21 14:51:25 那张表：
 * 上＝自主设计（只剩「箭头循环 + 循环里放一个特殊盘『歌单管理』」）；中＝既有形制复述；
 * 下＝既有形制复述（播放模式、当前播放状态、锁屏继续播开关随复述自带，不读上区档位——15:28:23）。
 *
 * 三段各占固定高度、中间列表吃剩余空间（同 `NotesPage` 的分层思路；本页不做上划连续进阶）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPage(
    vm: MusicViewModel,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsState()
    val playbackState by vm.playback.state.collectAsState()
    val keepPlaying by vm.keepPlayingWhenLocked.collectAsState(initial = false)
    val context = LocalContext.current

    // 导入失败/取消的用户侧信号＝Toast（人裁 2026-12-22 20:41:15），文案按档分
    // （人裁 2026-12-23T00:29:39「Toast 文案要分档」；具体措辞＝AI 补）。
    // 只在 noticeSeq 变化时弹一次，采样不重复弹。
    var lastNoticeSeq by remember { mutableStateOf(playbackState.noticeSeq) }
    LaunchedEffect(playbackState.noticeSeq) {
        if (playbackState.noticeSeq == lastNoticeSeq) return@LaunchedEffect
        lastNoticeSeq = playbackState.noticeSeq
        val res = when (playbackState.notice) {
            MusicNotice.SAF_CANCELLED -> R.string.music_notice_saf_cancelled
            MusicNotice.IMPORT_FAILED -> R.string.music_notice_import_failed
            MusicNotice.IMPORT_UNSUPPORTED -> R.string.music_notice_import_unsupported
            MusicNotice.PLAY_FAILED -> R.string.music_notice_play_failed
            null -> null
        }
        if (res != null) {
            android.widget.Toast.makeText(context, res, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // 「添加音乐」曲库档那一格 = SAF（人裁 2026-12-22 05:56:38：只在曲库档是 SAF）。
    // 选择器走仓内现成双路（filePickerHost：SAF 三层链 / 内置整页），出口同形给 Uri?。
    val importHost = filePickerHost(useBuiltin = vm.useBuiltinFilePicker()) { uri -> vm.onImportPicked(uri) }

    Scaffold(
        topBar = {
            if (state.searching) {
                TopAppBar(
                    title = {
                        OutlinedTextField(
                            value = state.searchQuery.orEmpty(),
                            onValueChange = vm::updateSearch,
                            placeholder = { Text(stringResource(R.string.music_search_hint)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    },
                    navigationIcon = {},
                    actions = {
                        IconButton(onClick = vm::closeSearch) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.music_page_title)) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_cd_back))
                        }
                    },
                    actions = {
                        // 搜索＝全库搜索、入口在页顶栏图标（人裁 14:14:05，不是歌单内搜索）
                        IconButton(onClick = vm::openSearch) {
                            Icon(Icons.Default.Search, contentDescription = stringResource(R.string.music_search_entry))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
        ) {
            SlotHeader(vm = vm, state = state)

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            // 中区：同一块几何换内容，不叠层（列表只有三种内容）
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.searching -> SearchList(vm = vm, results = state.searchResults, playbackState = playbackState)
                    state.currentSlot is MusicSlot.PlaylistManager ->
                        PlaylistManagerList(vm = vm, playlists = state.playlists, counts = state.playlistEntryCounts)
                    else -> EntryList(
                        vm = vm,
                        entries = state.entries,
                        isLibrarySlot = state.currentSlot is MusicSlot.Library,
                        playbackState = playbackState,
                        onAddRow = {
                            // 两档同名同款（12-23T00:29:38），动作不同：曲库档 SAF、盘档映射
                            if (state.currentSlot is MusicSlot.Library) importHost.open(MUSIC_MIME_GROUPS)
                            else vm.openMappingPicker()
                        },
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            PlayerControls(vm = vm, playbackState = playbackState, keepPlaying = keepPlaying)
        }
    }

    if (state.mappingPickerOpen) {
        MappingPickerDialog(vm = vm, candidates = state.mappingCandidates)
    }
    state.renamingPlaylist?.let { playlist ->
        RenamePlaylistDialog(vm = vm, initialName = playlist.name)
    }
}

// ── 上区：切盘（自主设计只剩「箭头循环 + 循环里的特殊盘」；封面+标题+meta 是抄既有模子，15:43:53）──

/**
 * 上区切盘：箭头循环之外加左右拖曳（人裁 2026-12-24：抄记事本 `NotesPage` 的左右拖曳）。
 * 形制逐项对齐记事本切月：`Animatable` 承载「档位偏移」、1:1 跟手（`-dx / 内容区宽`）、
 * 预渲染 -1/0/+1 三档固定不变、动画只平移 `graphicsLayer` 不重建、松手 12dp 阈值吸附一档、
 * `spring()` 动画结束后切基准档并 `snapTo(0f)` 保证视觉连续。
 */
@Composable
private fun SlotHeader(vm: MusicViewModel, state: com.meapet.mobile.viewmodel.MusicUiState) {
    val slots = state.slots
    if (slots.isEmpty()) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val slotAnim = remember { Animatable(0f) }
    val slotOffset by slotAnim.asState()
    var contentWpx by remember { mutableStateOf(1f) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        // 12dp 阈值（抄 NotesPage 切月阈值：轻扫即切一档）
                        val step = if (contentWpx * kotlin.math.abs(slotAnim.value) >= with(density) { 12.dp.toPx() }) {
                            if (slotAnim.value > 0) 1 else -1
                        } else 0
                        scope.launch {
                            slotAnim.animateTo(step.toFloat(), spring())
                            // 动画结束后切基准档并归零：视觉位置不变（档内容整体平移一档），视觉连续不卡
                            if (step != 0) {
                                vm.selectSlot(step)
                                slotAnim.snapTo(0f)
                            }
                        }
                    },
                    onDragCancel = { scope.launch { slotAnim.animateTo(0f, spring()) } },
                ) { change, dragAmount ->
                    change.consume()
                    // 手指左滑 dx<0 → 下一档（offset 正）；1:1 跟手，无倍率
                    val deltaSlots = -dragAmount.x / contentWpx
                    scope.launch {
                        slotAnim.snapTo((slotAnim.value + deltaSlots).coerceIn(-1.5f, 1.5f))
                    }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { vm.selectSlot(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.music_slot_prev))
        }
        Box(
            Modifier
                .weight(1f)
                .clip(RectangleShape)
                .onSizeChanged { contentWpx = it.width.coerceAtLeast(1).toFloat() },
        ) {
            // 三档固定预渲染：拖曳只改 translationX，文字不重排、不重建
            (-1..1).forEach { i ->
                val idx = (state.slotIndex + i + slots.size) % slots.size
                SlotHeaderContent(
                    vm = vm,
                    state = state,
                    slot = slots[idx],
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = contentWpx * (i - slotOffset) },
                )
            }
        }
        IconButton(onClick = { vm.selectSlot(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.music_slot_next))
        }
    }
}

@Composable
private fun SlotHeaderContent(
    vm: MusicViewModel,
    state: com.meapet.mobile.viewmodel.MusicUiState,
    slot: MusicSlot,
    modifier: Modifier = Modifier,
) {
    val (coverEntryId, coverName, title, metaText) = when (slot) {
        is MusicSlot.Library -> {
            val all = vm.entriesOf(slot)
            val first = all.firstOrNull()
            quadOf(first?.id, first?.name ?: "", stringResource(R.string.music_slot_library),
                stringResource(R.string.music_entries_count, all.size))
        }
        is MusicSlot.Playlist -> {
            val playlist = state.playlists.firstOrNull { it.id == slot.id }
            val owned = vm.entriesOf(slot)
            val first = owned.firstOrNull()
            quadOf(first?.id, first?.name ?: "", playlist?.name ?: "",
                stringResource(R.string.music_entries_count, owned.size))
        }
        MusicSlot.PlaylistManager -> quadOf(
            null, "", stringResource(R.string.music_slot_manager),
            stringResource(R.string.music_playlists_count, state.playlists.size),
        )
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // 盘的封面＝该盘第一首歌的封面；缺封面回落「名称首字 + 主题色底」（人裁随 3 一起定，照抄 Aurora/椒盐）
        if (coverEntryId != null) {
            MusicEntryCover(entryId = coverEntryId, name = coverName, size = 64.dp)
        } else {
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (slot is MusicSlot.PlaylistManager) Icons.Default.LibraryMusic else Icons.AutoMirrored.Filled.PlaylistPlay,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(metaText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun quadOf(a: String?, b: String, c: String, d: String) = Quad(a, b, c, d)

private data class Quad(val a: String?, val b: String, val c: String, val d: String)

// ── 中区 ①：当前档的歌曲列表（末行＝同款「添加音乐」横条；左滑两档不同语义、长按排序）──

/** 放置目标边缘（抄 ProviderPage 的 DropEdge，对齐 dsh data-drop-target）。 */
private enum class EntryDropEdge { BEFORE, AFTER }

/** 列表级拖拽排序态：正拖的行 id + 放置目标 (目标行 index, before?)。 */
private class ReorderState {
    var draggingId by mutableStateOf<String?>(null)
    var dropTarget by mutableStateOf<Pair<Int, Boolean>?>(null)
}

/**
 * 歌曲列表与歌单管理列表共用的「左滑删除 ＋ 长按拖拽排序」行外壳
 * （人裁 2026-12-24：歌单管理的上下和删除对齐歌曲的左划删除和长按拖曳）。
 *
 * 手势与视觉只落这一处：左滑滑出可点删除按钮（自绘横滑＋前景不透明 surface 底）；
 * 长按起步纵向拖（detectDragGesturesAfterLongPress）＋ graphicsLayer 半透明跟手＋zIndex 浮顶
 * ＋目标行斜纹斑马线（drawWithContent），松手把目标位移交给 [onMove]。
 */
@Composable
private fun SwipeReorderRow(
    itemId: String,
    index: Int,
    itemCount: Int,
    rowH: Float,
    reorder: ReorderState,
    accent: androidx.compose.ui.graphics.Color,
    revealText: String,
    onDelete: () -> Unit,
    onMove: (Int) -> Unit,
    foreground: @Composable (Modifier, Boolean, () -> Unit) -> Unit,
) {
    val revealWidth = 112.dp
    val revealPx = with(LocalDensity.current) { revealWidth.toPx() }
    val offsetX = remember(itemId) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val revealed by remember { derivedStateOf { offsetX.value <= -revealPx * 0.5f } }
    val collapse: () -> Unit = { scope.launch { offsetX.animateTo(0f) } }
    // 长按排序（人裁 2026-12-24T04:03:18 ③）：快速横滑归左滑删除，长按起步归排序（slop/超时天然互斥）
    var dragY by remember(itemId) { mutableStateOf(0f) }
    val dragging = reorder.draggingId == itemId
    val dt = reorder.dropTarget
    val dropEdge = when {
        dt != null && dt.first == index && dt.second -> EntryDropEdge.BEFORE
        dt != null && dt.first == index && !dt.second -> EntryDropEdge.AFTER
        else -> null
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 提层级（真机验收 12-24 判红⑥）：LazyColumn 按文档序绘制，向下拖时下文序在后的行
            // 会盖在跟手的行之上；zIndex 让正拖的那行浮在最上。
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                alpha = if (dragging) 0.5f else 1f
                translationY = if (dragging) dragY else 0f
            }
            // 斜纹细线：对齐 ProviderPage/dsh 的 55°/125° 斑马线，画在目标行上/下边缘。
            // drawWithContent 先画内容再画线（行紧贴＋不透明前景会把 drawBehind 的线整个盖掉）。
            .drawWithContent {
                drawContent()
                val edgeY = when (dropEdge) {
                    EntryDropEdge.BEFORE -> 0f
                    EntryDropEdge.AFTER -> size.height
                    null -> return@drawWithContent
                }
                val step = 7f
                var x = -size.height
                while (x < size.width) {
                    drawLine(accent, Offset(x, edgeY + 6f), Offset(x + 6f, edgeY), strokeWidth = 1.5f)
                    drawLine(accent, Offset(x, edgeY), Offset(x + 6f, edgeY + 6f), strokeWidth = 1.5f)
                    x += step
                }
            },
    ) {
        // 左滑滑出的删除层：滑出过半 enabled 才可点，点它直接删/解散（不二次确认、不撤销条）
        Row(
            modifier = Modifier
                .matchParentSize()
                .background(MaterialTheme.colorScheme.errorContainer)
                .clickable(enabled = revealed) { onDelete() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = revealText,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            )
        }
        foreground(
            Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.surface)
                .pointerInput(itemId) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                offsetX.animateTo(if (offsetX.value <= -revealPx * 0.5f) -revealPx else 0f)
                            }
                        },
                        onDragCancel = { scope.launch { offsetX.animateTo(0f) } },
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            offsetX.snapTo((offsetX.value + dragAmount).coerceIn(-revealPx, 0f))
                        }
                    }
                }
                .pointerInput(itemId, index, itemCount) {
                    // key 带 index 与条目数：排序提交后列表重排，手势必须重启，否则捕获的 index 陈旧
                    detectDragGesturesAfterLongPress(
                        onDragStart = { dragY = 0f; reorder.draggingId = itemId },
                        onDragEnd = {
                            val target = reorder.dropTarget
                            if (target != null && target.first != index) onMove(target.first - index)
                            dragY = 0f; reorder.draggingId = null; reorder.dropTarget = null
                        },
                        onDragCancel = {
                            dragY = 0f; reorder.draggingId = null; reorder.dropTarget = null
                        },
                    ) { change, drag ->
                        change.consume()
                        dragY += drag.y
                        val delta = (dragY / rowH).toInt()
                        val target = (index + delta).coerceIn(0, itemCount - 1)
                        reorder.dropTarget = if (target == index) null else target to (delta < 0)
                    }
                },
            revealed,
            collapse,
        )
    }
}

@Composable
private fun EntryList(
    vm: MusicViewModel,
    entries: List<MusicEntry>,
    isLibrarySlot: Boolean,
    playbackState: com.meapet.mobile.music.MusicPlaybackState,
    onAddRow: () -> Unit,
) {
    val reorder = remember { ReorderState() }
    // 半行判定用的行高：封面 48dp + 上下 8dp padding（ProviderPage 用 72f 对应它自己的行几何）
    val rowH = with(LocalDensity.current) { 64.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val revealText = stringResource(if (isLibrarySlot) R.string.common_delete else R.string.music_remove_from_playlist)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (entries.isEmpty()) {
            item(key = "empty-hint") {
                Text(
                    text = stringResource(R.string.music_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                )
            }
        }
        itemsIndexed(entries, key = { _, e -> e.id }) { index, entry ->
            // 两档同手势、不同语义（人裁 12-22 20:33:50 + 20:41:15）：
            // 曲库档左滑＝删本体（连带清归属）；自建盘档左滑＝只去这一条归属、文件不动。
            SwipeReorderRow(
                itemId = entry.id,
                index = index,
                itemCount = entries.size,
                rowH = rowH,
                reorder = reorder,
                accent = accent,
                revealText = revealText,
                onDelete = { if (isLibrarySlot) vm.deleteEntry(entry.id) else vm.removeFromPlaylist(entry.id) },
                onMove = { delta -> vm.moveEntry(entry.id, delta) },
            ) { modifier, revealed, collapse ->
                EntryRow(
                    entry = entry,
                    isCurrent = playbackState.currentEntry?.id == entry.id,
                    isPlaying = playbackState.isPlaying,
                    // 已滑出时前景点一下收回去，不误触播放（左滑手势与点即播放不冲突）
                    onClick = { if (revealed) collapse() else vm.play(entry) },
                    modifier = modifier,
                )
            }
        }
        // 「添加音乐」沉在列表最下面（人裁 2026-12-24T04:03:18 ①）
        item(key = "add-row") {
            AddRow(onClick = onAddRow)
        }
    }
}

/** 同款添加横条：加号放在本应是封面的正方形位置（人裁 14:26:41 + 15:43:53）。
 * 文案两处分开（人 2026-12-24 报 BUG）：曲库/盘档＝「添加音乐」；
 * 歌单管理档＝「新建歌单」。两处都沉在本列最下面（人 2026-12-24 追加裁）。 */
@Composable
private fun AddRow(onClick: () -> Unit, labelRes: Int = R.string.music_add_entry) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
        }
        Spacer(Modifier.width(12.dp))
        Text(stringResource(labelRes), style = MaterialTheme.typography.bodyLarge)
    }
}

/** 歌列表行 = 左侧正方形歌封面 + 名称（人裁 14:26:41）。 */
@Composable
private fun EntryRow(
    entry: MusicEntry,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isCurrent) Modifier.background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicEntryCover(entryId = entry.id, name = entry.title, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text(
                entry.extension.uppercase(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isCurrent) {
            Icon(
                imageVector = if (isPlaying) Icons.AutoMirrored.Filled.PlaylistPlay else Icons.Default.Repeat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

// ── 中区 ②：「歌单管理」档的歌单列表（增删改排在这张列表里做）──

@Composable
private fun PlaylistManagerList(
    vm: MusicViewModel,
    playlists: List<com.meapet.mobile.music.MusicPlaylist>,
    counts: Map<String, Int>,
) {
    // 新建那一行的默认名在 Compose 上下文取好再交给 lambda：stringResource 不能在非组合调用里跑
    val newName = stringResource(R.string.music_new_playlist_default)
    // 与歌曲列表共用 SwipeReorderRow：左滑＝解散这张盘、长按＝调盘序（人裁 2026-12-24：对齐歌曲手势）
    val reorder = remember { ReorderState() }
    val rowH = with(LocalDensity.current) { 64.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val revealText = stringResource(R.string.common_delete)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (playlists.isEmpty()) {
            item(key = "no-playlist") {
                Text(
                    text = stringResource(R.string.music_no_playlist_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                )
            }
        }
        itemsIndexed(playlists, key = { _, p -> p.id }) { index, playlist ->
            SwipeReorderRow(
                itemId = playlist.id,
                index = index,
                itemCount = playlists.size,
                rowH = rowH,
                reorder = reorder,
                accent = accent,
                revealText = revealText,
                onDelete = { vm.deletePlaylist(playlist.id) },
                onMove = { delta -> vm.movePlaylist(playlist.id, delta) },
            ) { modifier, revealed, collapse ->
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .clickable(enabled = revealed) { collapse() }
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverPlaceholder(name = playlist.name, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.music_entries_count, counts[playlist.id] ?: 0),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // 重命名没动：人裁只把「上下 + 删除」换成歌曲那套手势
                    IconButton(onClick = { vm.beginRename(playlist) }) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.music_rename))
                    }
                }
            }
        }
        // 「新建歌单」沉在列表最下面（人裁 2026-12-24：与「添加音乐」一样排在最底下）
        item(key = "new-playlist") {
            AddRow(onClick = { vm.createPlaylist(newName) }, labelRes = R.string.music_new_playlist_default)
        }
    }
}

// ── 中区 ③：搜索命中（临时态，退出回到当前档、上区档名不变）──

@Composable
private fun SearchList(vm: MusicViewModel, results: List<MusicEntry>, playbackState: com.meapet.mobile.music.MusicPlaybackState) {
    if (results.isEmpty()) {
        Text(
            text = stringResource(R.string.music_search_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(results, key = { it.id }) { entry ->
            EntryRow(
                entry = entry,
                isCurrent = playbackState.currentEntry?.id == entry.id,
                isPlaying = playbackState.isPlaying,
                onClick = { vm.play(entry) },
            )
        }
    }
}

// ── 下区：简单播放控制（接 media3 官方槽位，不是自己画控件）──

/**
 * 官方槽位＝`media3-ui-compose-material3` 的 buttons/indicator（提案「下区复述的落地方式」）。
 * 快退·快进用人裁点名的 `SeekBackButton`/`SeekForwardButton`；增量取 media3 默认口径
 * （[com.meapet.mobile.music.MusicPlayback.SEEK_DELTA_MS] 由内核侧的 seekByDelta 落）。
 *
 * player 是内核惰性建的（没播过就没有）：官方按钮收 `Player?`，没建时它们自己禁用；
 * 点播放键经内核 togglePlay（有当前曲目或队列就现场 prepare），下一次状态发射后这里拿到 player。
 * 播放模式是**单个按钮循环切态**（人裁 15:25:21）——官方 `RepeatButton` 只有三态且与
 * `ShuffleButton` 分置，表达不了我方四档单按钮，所以这一格是自带件里唯一一处自绘（如实标注）。
 */
@Composable
private fun PlayerControls(
    vm: MusicViewModel,
    playbackState: com.meapet.mobile.music.MusicPlaybackState,
    keepPlaying: Boolean,
) {
    val player = vm.playback.playerOrNull()
    var volumeDialog by remember { mutableStateOf(false) }
    val volumePercent = (playbackState.volume * 100).roundToInt()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        // 当前播放状态显示（随下部复述自带）
        Text(
            text = playbackState.currentEntry?.title
                ?: stringResource(R.string.music_no_current),
            style = MaterialTheme.typography.bodyMedium,
            color = if (playbackState.currentEntry != null) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 控制排两端（人裁 2026-12-24：音量挪到那一行键的左右去；同一裁里播放模式放左端）：
            // 左＝播放模式（单按钮循环切态：顺序 → 列表循环 → 单曲循环 → 随机，人裁 15:25:21）
            IconButton(onClick = { vm.cycleMode() }) {
                Icon(
                    imageVector = when (playbackState.mode) {
                        MusicPlayMode.SEQUENTIAL -> Icons.AutoMirrored.Filled.FormatListBulleted
                        MusicPlayMode.LIST_LOOP -> Icons.Default.Repeat
                        MusicPlayMode.SINGLE_LOOP -> Icons.Default.RepeatOne
                        MusicPlayMode.SHUFFLE -> Icons.Default.Shuffle
                    },
                    contentDescription = stringResource(
                        when (playbackState.mode) {
                            MusicPlayMode.SEQUENTIAL -> R.string.music_mode_sequential
                            MusicPlayMode.LIST_LOOP -> R.string.music_mode_list_loop
                            MusicPlayMode.SINGLE_LOOP -> R.string.music_mode_single_loop
                            MusicPlayMode.SHUFFLE -> R.string.music_mode_shuffle
                        }
                    ),
                )
            }
            // 两个等权占位保证五个走带键仍然居中（两端挪进来后不再用 horizontalArrangement=Center）
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.playback.seekByDelta(false) }) {
                SeekBackButton(player = player)
            }
            PreviousButton(player = player, modifier = Modifier.size(36.dp))
            PlayPauseButton(
                player = player,
                modifier = Modifier.size(44.dp),
                onClick = { vm.playback.togglePlay() },
            )
            NextButton(player = player, modifier = Modifier.size(36.dp))
            IconButton(onClick = { vm.playback.seekByDelta(true) }) {
                SeekForwardButton(player = player)
            }
            Spacer(Modifier.weight(1f))
            // 右＝音量：图标＋百分比读数（「音量」二字省掉以保这一行的宽度；无障碍名仍在）。
            // 点它开弹窗调（人裁 12-24T04:03:18 ②：音量条太占地方），弹窗内滑标拖动即生效。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { volumeDialog = true },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = stringResource(R.string.music_volume),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.music_volume_percent, volumePercent),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (player != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PositionText(player)
                ProgressSlider(player, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                DurationText(player)
            }
        } else {
            // 内核还没起：进度条位置留白，几何恒定（借 LightMusic 设计文档那条「控制排几何不受曲目文本长度影响」）
            Spacer(Modifier.height(20.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 锁屏继续播开关随下部复述自带（人裁 14:51:25）。
            // 不复用 SettingsSwitchRow：那是 ui.screen.settings 包 internal，跨包不可见；这里用 material3 Switch。
            Switch(checked = keepPlaying, onCheckedChange = vm::setKeepPlayingWhenLocked)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.music_keep_playing_row),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    if (volumeDialog) {
        VolumeDialog(vm = vm, initialVolume = playbackState.volume, onDismiss = { volumeDialog = false })
    }
}

/**
 * 音量弹窗（人裁 2026-12-24T04:03:18 ②）：滑标放弹窗里、实时显示百分比。
 * 滑标用本地值驱动（拖动即所见），每一格都现调 vm.setVolume——内核那边现落 player.volume 并持久化。
 */
@Composable
private fun VolumeDialog(vm: MusicViewModel, initialVolume: Float, onDismiss: () -> Unit) {
    var volume by remember { mutableStateOf(initialVolume) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.music_volume)) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = volume,
                    onValueChange = { v -> volume = v; vm.setVolume(v) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.music_volume_percent, (volume * 100).roundToInt()),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
}

// ── 弹窗三枚 ──

/** 盘档「添加音乐」的映射选择面：我方曲库索引列表（SAF browse 不到私有目录，取证见提案）。 */
@Composable
private fun MappingPickerDialog(vm: MusicViewModel, candidates: List<MusicEntry>) {
    AlertDialog(
        onDismissRequest = vm::closeMappingPicker,
        title = { Text(stringResource(R.string.music_mapping_title)) },
        text = {
            if (candidates.isEmpty()) {
                Text(stringResource(R.string.music_mapping_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(modifier = Modifier.height(280.dp)) {
                    items(candidates, key = { it.id }) { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { vm.mapEntry(entry.id) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicEntryCover(entryId = entry.id, name = entry.title, size = 40.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(entry.title, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = vm::closeMappingPicker) { Text(stringResource(R.string.common_close)) } },
    )
}

@Composable
private fun RenamePlaylistDialog(vm: MusicViewModel, initialName: String) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = vm::cancelRename,
        title = { Text(stringResource(R.string.music_rename)) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text(stringResource(R.string.music_playlist_name)) })
        },
        confirmButton = { TextButton(onClick = { vm.commitRename(name) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = vm::cancelRename) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** SAF 可听的音频 MIME（白名单六种；SAF 侧按 MIME 组过滤，落盘扩展名再按 MusicLibrary.FORMATS 判）。 */
private val MUSIC_MIME_GROUPS = listOf(
    "audio/*",
    "application/ogg",
)
