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

package com.meapet.mobile.ui.screen.settings

import android.graphics.PixelFormat
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.meapet.mobile.R
import com.meapet.mobile.live2d.PetExpressionAliases
import com.meapet.mobile.live2d.PetExpressions
import com.meapet.mobile.live2d.PetFiles
import com.meapet.mobile.live2d.PetFormApplier
import com.meapet.mobile.live2d.PetFormStore
import com.meapet.mobile.live2d.core.PetRenderBackend
import com.meapet.mobile.live2d.core.PetTexturePresenter
import com.meapet.mobile.ui.component.MorphingFlowerLoader
import com.meapet.mobile.viewmodel.SettingsUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 表情设置（用户 2027-01）：入口先读形象列表（内置 + 已导入 Live2D），
 * 选中进入表情编辑页 —— 左侧像主界面一样显示该模型（实时预览），右侧一列列出全部表情：
 * - 单击 = 显示该表情（执行 3 秒自动淡出）；
 * - 长按 = 重命名（改名供 AI 理解；AI 提示词/（/名称）标记/主界面按钮都用改名后的显示名）。
 */
@Composable
internal fun ExpressionModelSection(state: SettingsUiState, onPick: (String) -> Unit) {
    Text(
        stringResource(R.string.settings_expressions_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )
    // 内置形象也进列表（一般没有 exp3，进去会提示没有表情文件）
    ExpressionModelRow(
        title = stringResource(R.string.settings_petform_builtin),
        subtitle = stringResource(R.string.settings_petform_builtin_sub),
        onClick = { onPick("") },
    )
    val live2dForms = state.petForms.filter { it.type == "live2d" }
    live2dForms.forEach { form ->
        val sourceLabel = form.derivedFrom?.let { srcId ->
            state.petForms.firstOrNull { it.id == srcId }?.displayName ?: srcId
        }
        ExpressionModelRow(
            title = form.displayName,
            subtitle = if (sourceLabel != null)
                stringResource(R.string.settings_petform_wash_from_fmt, sourceLabel)
            else stringResource(R.string.settings_petform_prefix_live2d),
            onClick = { onPick("live2d:" + form.id) },
        )
    }
    if (live2dForms.isEmpty()) {
        Text(
            stringResource(R.string.settings_expressions_no_imported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun ExpressionModelRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "›",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 表情编辑页：左侧模型预览 + 右侧表情列表（单击显示 / 长按重命名）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExpressionEditorScreen(modelKey: String) {
    val context = LocalContext.current
    val store = remember { PetFormStore(context) }
    val dir = remember(modelKey) {
        if (modelKey.startsWith("live2d:")) {
            store.dirOf(modelKey.removePrefix("live2d:")).takeIf { it.isDirectory }
        } else null
    }
    val aliasKey = remember(modelKey) {
        dir?.let { PetExpressionAliases.modelKey(it.absolutePath) } ?: PetExpressionAliases.BUILTIN_KEY
    }
    var originals by remember(modelKey) { mutableStateOf<List<String>>(emptyList()) }
    var aliases by remember(modelKey) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember(modelKey) { mutableStateOf(true) }
    var renaming by remember { mutableStateOf<String?>(null) }
    /** 长按弹出的操作菜单目标（重命名 / 删除）。 */
    var actionTarget by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // 表情列表：model3 声明 + 目录扫描（含去水印派生回源），与加载端同一套发现逻辑
    LaunchedEffect(modelKey) {
        loading = true
        val res = withContext(Dispatchers.IO) {
            val refs = readModelRefs(context, dir)
            val found = if (refs != null) PetExpressions.discover(dir, refs) else LinkedHashMap()
            found.keys.toList() to PetExpressionAliases.aliasesFor(context, aliasKey)
        }
        originals = res.first
        aliases = res.second
        loading = false
    }

    // 预览：后端是进程级单例，进页时把来源临时切到选中的形象，退出时还原并重载。
    // 若选中的正是当前形象则无需切换（不打断当前形象）。
    DisposableEffect(modelKey) {
        val prev = PetFiles.currentSource
        val target = PetFormApplier.resolveSource(context, modelKey)
        val swapped = target != prev
        if (swapped) {
            PetFiles.setSource(target)
            PetRenderBackend.requestLoad()
        }
        onDispose {
            if (swapped) {
                PetFiles.setSource(prev)
                PetRenderBackend.requestLoad()
            }
        }
    }

    // 预览背景 = 页面背景板色（surface，与设置页其余区域同色，不再另加一层纯色覆盖）。
    // GLSurfaceView 是「在窗口上打洞」的 SurfaceView——若自身透明，洞会露出窗口后面的
    // 主界面 GLSurfaceView（主宠物+壁纸），所以预览 surface 用不透明清屏、颜色取同一背景板色。
    val previewBg = MaterialTheme.colorScheme.surface

    Row(Modifier.fillMaxSize()) {
        // 左侧：模型实时预览（与主界面同一套渲染后端）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            ExpressionPreviewView(previewBg, Modifier.fillMaxSize())
            if (loading) MorphingFlowerLoader(size = 28.dp)
        }
        // 右侧：表情列表
        Surface(
            modifier = Modifier
                .width(156.dp)
                .fillMaxHeight(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
                Text(
                    stringResource(R.string.settings_expressions_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MorphingFlowerLoader(size = 20.dp)
                    }
                    originals.isEmpty() -> Text(
                        stringResource(R.string.settings_expressions_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(originals, key = { it }) { original ->
                            val shown = PetExpressionAliases.displayName(aliases[original], original)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { PetRenderBackend.triggerExpression(shown) },
                                        onLongClick = { actionTarget = original },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    shown,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (shown != original) {
                                    Text(
                                        stringResource(R.string.settings_expressions_original_fmt, original),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            }
        }
    }

    // 长按 → 操作菜单：重命名 / 删除（用户 2027-01：删除不可逆）
    actionTarget?.let { original ->
        val shownName = PetExpressionAliases.displayName(aliases[original], original)
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(shownName) },
            text = {
                Column {
                    TextButton(
                        onClick = {
                            actionTarget = null
                            renaming = original
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.settings_expressions_action_rename)) }
                    TextButton(
                        onClick = {
                            actionTarget = null
                            val modelDir = dir
                            if (modelDir == null) {
                                // 内置模型在 assets 里，无文件可删（正常也不会有表情）
                                Toast.makeText(
                                    context, R.string.settings_expressions_delete_failed, Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        val refs = readModelRefs(context, modelDir)
                                        val found = if (refs != null) {
                                            PetExpressions.discover(modelDir, refs)
                                        } else LinkedHashMap()
                                        val rel = found[original]
                                        if (rel == null) false else {
                                            val deleted = PetExpressions.deleteExpression(
                                                modelDir = modelDir,
                                                modelJsonFile = File(modelDir, PetFormStore.MODEL_JSON),
                                                original = original,
                                                rel = rel,
                                                allowedRoot = PetFiles.root(context),
                                            )
                                            if (deleted) runCatching {
                                                PetExpressionAliases.setAlias(context, aliasKey, original, null)
                                            }
                                            deleted
                                        }
                                    }
                                    if (ok) {
                                        originals = originals - original
                                        aliases = aliases - original
                                        // 预览中的后端还装着旧列表：重载让按钮/提示词名单同步去掉这条
                                        PetRenderBackend.requestLoad()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.settings_expressions_delete_failed,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.settings_expressions_action_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { actionTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    // 重命名对话框（保存后立刻刷新后端显示名；退出预览时也会按新名字重算）
    renaming?.let { original ->
        val shownNow = PetExpressionAliases.displayName(aliases[original], original)
        var text by remember(original) { mutableStateOf(shownNow) }
        var error by remember(original) { mutableStateOf<String?>(null) }
        val invalidMsg = stringResource(R.string.settings_expressions_name_invalid)
        val dupMsg = stringResource(R.string.settings_expressions_name_duplicate)
        val failedMsg = stringResource(R.string.settings_expressions_name_save_failed)
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.settings_expressions_rename_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it; error = null },
                        singleLine = true,
                        label = { Text(stringResource(R.string.settings_expressions_rename_label)) },
                    )
                    error?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    Text(
                        stringResource(R.string.settings_expressions_original_fmt, original),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = text.trim()
                    when {
                        !PetExpressionAliases.isValidName(trimmed) -> error = invalidMsg
                        // 同模型内显示名不能撞车（否则提示词列表与（/名称）解析会有歧义）
                        originals.any { o ->
                            o != original && PetExpressionAliases.displayName(aliases[o], o) == trimmed
                        } -> error = dupMsg
                        else -> {
                            val toStore = if (trimmed == original) null else trimmed
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    runCatching {
                                        PetExpressionAliases.setAlias(context, aliasKey, original, toStore)
                                    }.isSuccess
                                }
                                if (saved) {
                                    aliases =
                                        if (toStore == null) aliases - original else aliases + (original to toStore)
                                    PetRenderBackend.refreshExpressionNames()
                                    renaming = null
                                } else {
                                    error = failedMsg
                                }
                            }
                        }
                    }
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (aliases.containsKey(original)) {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    PetExpressionAliases.setAlias(context, aliasKey, original, null)
                                }.isSuccess
                            }
                            if (saved) {
                                aliases = aliases - original
                                PetRenderBackend.refreshExpressionNames()
                            }
                            renaming = null
                        }
                    } else {
                        renaming = null
                    }
                }) { Text(stringResource(R.string.settings_expressions_reset_name)) }
            },
        )
    }
}

/** 读模型的 FileReferences：用户导入读目录内 mea.model3.json；内置读 assets 同名文件。 */
private fun readModelRefs(context: android.content.Context, dir: File?): JSONObject? = runCatching {
    val text = if (dir != null) {
        File(dir, PetFormStore.MODEL_JSON).readText()
    } else {
        // 内置 Live2D 模型（与 PetRenderBackend.MODEL_DIR_NAME / MODEL_JSON_NAME 对齐）
        context.assets.open("live2d/mea_live2d/mea.model3.json").bufferedReader().use { it.readText() }
    }
    JSONObject(text).optJSONObject("FileReferences")
}.getOrNull()

/**
 * 预览用 GLSurfaceView：取后端帧 → 按内容比例尽量放大铺进预览区（不套主界面摆位）。
 *
 * 背景为不透明纯色（[bgColor]）：SurfaceView 的 surface 在窗口后面，透明清屏会打洞露出
 * 主界面的 GLSurfaceView（主宠物+壁纸）——必须 OPAQUE + 不透明 clear。
 */
@Composable
private fun ExpressionPreviewView(bgColor: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val argb = android.graphics.Color.rgb(
        (bgColor.red * 255f + 0.5f).toInt().coerceIn(0, 255),
        (bgColor.green * 255f + 0.5f).toInt().coerceIn(0, 255),
        (bgColor.blue * 255f + 0.5f).toInt().coerceIn(0, 255),
    )
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            GLSurfaceView(ctx).apply {
                holder.setFormat(PixelFormat.OPAQUE)
                setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                setEGLContextClientVersion(2)
                setRenderer(ExpressionPreviewRenderer(argb))
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                setPreserveEGLContextOnPause(false)
            }
        },
    )
}

private class ExpressionPreviewRenderer(bgColor: Int) : GLSurfaceView.Renderer {
    private val presenter = PetTexturePresenter()
    /** 不透明清屏色（ARGB，alpha 恒 255）。 */
    @Volatile
    private var bg = bgColor
    private var w = 0
    private var h = 0

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        presenter.onContextCreated()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        w = width
        h = height
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val c = bg
        GLES20.glClearColor(
            ((c shr 16) and 0xFF) / 255f,
            ((c shr 8) and 0xFF) / 255f,
            (c and 0xFF) / 255f,
            1f,
        )
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        presenter.drawPreview(w, h)
    }
}
