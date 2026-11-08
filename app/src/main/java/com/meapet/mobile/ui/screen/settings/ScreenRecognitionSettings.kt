package com.meapet.mobile.ui.screen.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import rikka.shizuku.Shizuku
import com.meapet.mobile.screen.InstalledApp
import com.meapet.mobile.screen.SCREEN_VISION_MAX_FAILURES
import com.meapet.mobile.screen.visionBranchLocks
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.shizuku.ShizukuAuth
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.ui.onboarding.OnboardingTour
import com.meapet.mobile.ui.onboarding.TourStep
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

// ═══════════════════════════════════════════════════
//  识屏：总开关 + 无障碍状态 + 周期参数入口 + 黑名单页入口
// ═══════════════════════════════════════════════════

/**
 * 识屏页的**四块**（人 2026-11-06 裁：对照对话两块、语音三块，识屏原先整页一张卡，
 * 视觉上把「前台检测 / 图像通道 / 周期看 / 黑名单」全做成了「识屏总开关」的子项）。
 * 调用方每块套一张 SettingsCard，这里只负责各块的内容。
 */

/**
 * 块一：总开关 + 前台检测。
 *
 * 总开关自己**永远不灰**（灰了就没法开）；前台检测是它的下游，关着就变灰不可点。
 * 从系统无障碍页回来时重读服务态——三档读数（未启用 / 已启用但没绑上 / 已连上）都在卡片里说。
 */
@Composable
internal fun ScreenRecognitionMasterCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    val context = LocalContext.current

    // 从系统无障碍设置返回时刷新服务启用态（前台检测能不能真跑起来取决于它）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshScreenRecognitionServiceEnabled()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    TourHole(TourStep.SCREEN_MASTER) {
        SettingsSwitchRow(
            label = "识屏总开关",
            description = screenMasterNotice(state.screenRecEnabled, state.screenServiceState),
            checked = state.screenRecEnabled,
            darkTheme = darkTheme,
            onCheckedChange = { viewModel.updateScreenRecognitionEnabled(it) }
        )
    }

    Spacer(Modifier.height(8.dp))
    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        TourHole(TourStep.SCREEN_SERVICE) {
            ServiceStatusCard(
                state = state.screenServiceState,
                onOpenAccessibilitySettings = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
        }
    }

    // Shizuku 格不受识屏总开关管：授权面是系统侧事实，与本案开关无关（第一步只给入口）。
    Spacer(Modifier.height(8.dp))
    ShizukuStatusCard()

    if (!state.screenRecEnabled) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "总开关关着：下面三块（图像通道 / 周期看 / 黑名单）都已变灰，" +
                "要点它们得先把这一格打开。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 块二：图像通道（OCR 与画面两路）。
 *
 * 「启用识图」是**伞开关**：它关掉时，云端与本地两枝都不存在（不渲染），
 * 画面既不发出去也不在本机看。伞开着时，云端与本地**二选一**（人 2026-11-06 裁）：
 * 开云端任一档会自动关本地，开本地会自动关云端两档；没被选中的那一枝整块变灰不可点，
 * 并给一句为什么——灰而不说原因，用户会以为那一枝坏了。
 *
 * 锁的方向**不对称**：本地枝"云端一开就锁"，云端枝只在"本地独占"时锁。因为两枝同时为真在
 * 改版前是合法状态（老配置与老备份都可能带过来），双向都锁等于把页面锁死；给云端留活口，
 * 它一被操作就把本地关掉，旧状态就此收拢，优先级也和 `resolveScreenRoute` 一致。
 */
@Composable
internal fun ScreenImageChannelCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    local: SettingsLocalState,
    darkTheme: Boolean,
) {
    val cloudPicked = state.screenVisionChatModel || state.screenVisionTwoModel
    val localPicked = state.screenLocalVisionEnabled
    // 锁的方向不对称，理由见 visionBranchLocks 的注释
    val (cloudLocked, localLocked) = visionBranchLocks(cloudPicked, localPicked)

    // 引导指到哪儿就展开到哪儿：小节默认折起，不替用户展开，洞会指在一个收起的标题上
    val tourWants: (TourStep) -> Boolean = { step -> OnboardingTour.active && OnboardingTour.step == step }
    var channelOpen by rememberSaveable { mutableStateOf(false) }

    TourHole(TourStep.SCREEN_OCR) {
        CollapsibleSection(
            title = "图像通道",
            summary = imageChannelSummary(state),
            expanded = channelOpen || tourWants(TourStep.SCREEN_OCR),
            onToggle = { channelOpen = !channelOpen }
        ) {
            val ocrApiSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val ocrModelReady = state.ppOcrModelState is PpOcrModelState.Ready
            SettingsSwitchRow(
                label = "启用图像通道",
                description = when {
                    !ocrApiSupported -> "需 Android 11 及以上"
                    !ocrModelReady -> "需先从本地导入 OCR 模型"
                    state.screenOcrEnabled -> "已开启：文字读空时截取屏幕像素，仅在本地识字、不上传"
                    else -> "关闭中：只读窗口文字，绝不截屏"
                },
                checked = state.screenOcrEnabled && ocrApiSupported && ocrModelReady,
                darkTheme = darkTheme,
                onCheckedChange = { viewModel.updateScreenOcrEnabled(it) },
                enabled = ocrApiSupported && ocrModelReady
            )
            Spacer(Modifier.height(8.dp))
            OcrModelCard(state, viewModel)

            Spacer(Modifier.height(12.dp))
            // 洞框在伞开关这一行：云端/本地两枝要伞拨开才存在，洞框不住不存在的节点
            TourHole(TourStep.SCREEN_CLOUD) {
                SettingsSwitchRow(
                    label = "启用识图",
                    description = if (state.screenVisionEnabled)
                        "已开启：可以看画面了。云端与本地二选一——云端把整屏画面发到你配置的 API，本地只在本机看"
                    else
                        "关闭中：只看窗口文字与本地 OCR，画面一律不看",
                    checked = state.screenVisionEnabled,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateScreenVisionEnabled(it) }
                )
            }

            if (state.screenVisionEnabled) {
                Spacer(Modifier.height(8.dp))
                var cloudOpen by rememberSaveable { mutableStateOf(true) }
                // 云端这枝只在"本地独占"时才锁。不能写成 blockedWhen(localPicked)：
                // 改之前两格本来就允许同时开（老配置、老备份恢复出来都可能是 both-on），
                // 双向都锁就成了死锁——两枝一起灰，用户谁也点不动，只能去关伞开关。
                // 优先级与 resolveScreenRoute 一致：云端赢，所以 both-on 时云端仍可操作，
                // 用户在这里动一下云端任一档，就顺带把本地那格自动关掉（互斥单选收拢旧状态）。
                Column(modifier = Modifier.blockedWhen(cloudLocked)) {
                    CollapsibleSection(
                        title = "云端识图",
                        summary = cloudVisionSummary(state),
                        expanded = cloudOpen,
                        onToggle = { cloudOpen = !cloudOpen }
                    ) {
                        SettingsSwitchRow(
                            label = "聊天模型支持识图",
                            description = "由「检测识图能力」自动判定；开启时整屏直发主模型，下面的转发档不可用",
                            checked = state.screenVisionChatModel,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenVisionChatModel(it) }
                        )
                        Spacer(Modifier.height(8.dp))
                        SettingsSwitchRow(
                            label = "独立识图模型转发",
                            description = "由识图模型先描述画面、再交聊天模型；与上一档互斥",
                            checked = state.screenVisionTwoModel,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenVisionTwoModel(it) },
                            enabled = !state.screenVisionChatModel
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = local.visionModel,
                            onValueChange = { local.visionModel = it },
                            label = { Text("云端识图模型") },
                            placeholder = { Text("如 qwen-vl-max；留空则不走两模型支") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .saveOnFocusChange { viewModel.updateScreenVisionModel(local.visionModel) },
                            singleLine = true,
                            enabled = !state.screenVisionChatModel && state.screenVisionTwoModel
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { viewModel.startVisionProbe() },
                            enabled = !state.visionProbeRunning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (state.visionProbeRunning) "检测中…" else "检测识图能力")
                        }
                        state.visionProbeMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        if (state.screenVisionFailCount >= SCREEN_VISION_MAX_FAILURES) {
                            Text(
                                text = "云端识图已连续失败 ${state.screenVisionFailCount} 次，已回退本地识屏。" +
                                    "修改配置或重新检测可恢复。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }
                if (cloudLocked) {
                    Text(
                        text = "已选本地识图，云端这一枝先灰着：要换云端，先把下面的「启用本地识图」关掉。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                Spacer(Modifier.height(8.dp))
                var localVisionOpen by rememberSaveable { mutableStateOf(true) }
                Column(modifier = Modifier.blockedWhen(localLocked)) {
                    CollapsibleSection(
                        title = "导入本地识图模型",
                        summary = localVisionSummary(state),
                        expanded = localVisionOpen,
                        onToggle = { localVisionOpen = !localVisionOpen }
                    ) {
                        SmolVlmModelCard(state, viewModel)
                        Spacer(Modifier.height(8.dp))
                        val visionModelReady = state.smolVlmModelState is SmolVlmModelState.Ready
                        // 这一格在你的树里没有，但我留着：它是"要不要在本机多花 10–30 秒看图"的
                        // 唯一 opt-in。导入了模型就自动看图，等于把成本与隐私决定权交给"装过模型"
                        SettingsSwitchRow(
                            label = "启用本地识图",
                            description = when {
                                !visionModelReady -> "需先从本地导入识图模型"
                                state.screenLocalVisionEnabled ->
                                    "已开启：截屏后在本机看图并补一句画面描述（多花 10–30 秒）"
                                else -> "关闭中：只读文字，不看画面"
                            },
                            checked = state.screenLocalVisionEnabled && visionModelReady,
                            darkTheme = darkTheme,
                            onCheckedChange = { viewModel.updateScreenLocalVisionEnabled(it) },
                            enabled = visionModelReady
                        )
                    }
                }
                if (localLocked) {
                    Text(
                        text = "已选云端通道，本地这一枝先灰着：要换本机看图，先把上面的云端两档都关掉。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

/** 块三：周期看（原「周期自动档」）。总开关关着时整块变灰不可点。 */
@Composable
internal fun ScreenAutoTriggerCard(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean,
) {
    var autoOpen by rememberSaveable { mutableStateOf(false) }
    val tourWants = OnboardingTour.active && OnboardingTour.step == TourStep.SCREEN_AUTO

    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        TourHole(TourStep.SCREEN_AUTO) {
            CollapsibleSection(
                title = "周期看",
                summary = autoTriggerSummary(state),
                expanded = autoOpen || tourWants,
                onToggle = { autoOpen = !autoOpen }
            ) {
                SettingsSwitchRow(
                    label = "启用周期看",
                    description = if (state.screenAutoTriggerEnabled)
                        "已开启：每隔 x±P 秒看一次屏并回应（熄屏跳过、失败不吵）"
                    else
                        "关闭中：只有你让它看的时候才看",
                    checked = state.screenAutoTriggerEnabled,
                    darkTheme = darkTheme,
                    onCheckedChange = { viewModel.updateScreenAutoTriggerEnabled(it) }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "触发节奏：每隔 x 秒尝试一次，加 ±P 秒随机偏移。熄屏时直接跳过且不发声，读不到时也不吵你。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT)
                )
                Spacer(Modifier.height(6.dp))
                val interval = state.screenRecIntervalSec.toFloat().coerceIn(SCREEN_REC_INTERVAL_RANGE)
                var intervalDraft by remember(state.screenRecIntervalSec) { mutableStateOf(interval) }
                Text(
                    text = "间隔 x：约 ${intervalDraft.toInt()} 秒",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = intervalDraft,
                    onValueChange = { intervalDraft = it },
                    onValueChangeFinished = { viewModel.updateScreenRecognitionIntervalSec(intervalDraft.toInt()) },
                    valueRange = SCREEN_REC_INTERVAL_RANGE,
                    steps = SCREEN_REC_INTERVAL_STEPS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
                )
                val jitter = state.screenRecJitterSec.toFloat().coerceIn(SCREEN_REC_JITTER_RANGE)
                var jitterDraft by remember(state.screenRecJitterSec) { mutableStateOf(jitter) }
                Text(
                    text = "随机偏移 P：± ${jitterDraft.toInt()} 秒",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = jitterDraft,
                    onValueChange = { jitterDraft = it },
                    onValueChangeFinished = { viewModel.updateScreenRecognitionJitterSec(jitterDraft.toInt()) },
                    valueRange = SCREEN_REC_JITTER_RANGE,
                    steps = SCREEN_REC_JITTER_STEPS,
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
                )
            }
        }
    }
}

/** 块四：进第三级黑名单页的入口。总开关关着时同样变灰不可点。 */
@Composable
internal fun ScreenBlacklistCard(state: SettingsUiState, onOpenBlacklist: () -> Unit) {
    Column(modifier = Modifier.blockedWhen(!state.screenRecEnabled)) {
        TourHole(TourStep.SCREEN_BLACKLIST) {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenBlacklist),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("黑名单", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (state.screenRecBlacklist.isEmpty()) "未排除任何应用（默认可读）"
                            else "已排除 ${state.screenRecBlacklist.size} 个应用（绝不读取）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 变灰**且不吃触摸**（人 2026-11-06 裁：总开关关着时下面各项"变灰且不可点"）。
 *
 * 只加 alpha 不够——里面的开关照样能点，那等于灰给用户看、行为上却允许他改；
 * 这里在 Initial 通道把这一子树的每颗事件都吞掉，触摸到不了里面的控件。
 */
@Composable
internal fun Modifier.blockedWhen(blocked: Boolean): Modifier =
    if (!blocked) this
    else this
        .alpha(0.4f)
        .pointerInput(blocked) {
            awaitEachGesture {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }

/**
 * 本地识图模型卡（SmolVLM2 三件套 + 词表，约 262MB）。
 * 与 OCR 卡同形：**只有本地导入**一条路，不下载、不打进 APK。
 */
@Composable
private fun SmolVlmModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importSmolVlmModelZip(it) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.smolVlmModelState) {
                is SmolVlmModelState.Ready -> {
                    Text("识图模型已导入", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "端侧看图模型就绪；画面只在本机推理、不上传",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deleteSmolVlmModel() }) { Text("删除模型") }
                }
                is SmolVlmModelState.Importing -> {
                    Text("正在导入识图模型…", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "三件套约 262MB，解压需要一点时间",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is SmolVlmModelState.Error -> {
                    Text("导入失败", style = MaterialTheme.typography.bodyLarge)
                    Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.launch(arrayOf("application/zip", "application/octet-stream")) }
                    ) { Text("重新导入") }
                }
                is SmolVlmModelState.NotImported -> {
                    Text("识图模型未导入", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "端侧看图需 SmolVLM2-256M（视觉编码器/解码器/词嵌入/词表，约 262MB）。从本地 zip 导入，不下载。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.launch(arrayOf("application/zip", "application/octet-stream")) }
                    ) { Text("从本地导入") }
                }
            }
        }
    }
}

/**
 * 识屏总开关那一行的说明。**开启后的后果写在关闭态这一支**——告知要落在拨开关之前，
 * 不是拨完之后（用户 2026-10-30 裁：「文案已经承担了弹窗的功能，不应该强行分割」）。
 */
internal fun screenMasterNotice(enabled: Boolean, service: ScreenRecognitionAccess.ServiceState): String =
    when {
        !enabled ->
            "关闭中：桌宠不读取任何屏幕内容；打开后，除黑名单里的应用外，前台应用默认可读"
        // 只有服务真在场，"可读"才是现值而不是许诺
        service == ScreenRecognitionAccess.ServiceState.BOUND -> "已开启：除黑名单外默认可读"
        service == ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND ->
            "已开启，但前台检测服务没绑上——现在一个字也读不到。系统里那一格是开着的，" +
                "这一步不用再去设置，见下方「前台检测」"
        else -> "已开启，但前台检测服务未启用——现在一个字也读不到，见下方「前台检测」"
    }

/**
 * 系统里已启用、服务却没绑上时的指引。与 [accessibilityEnableNotice] 是两种病，
 * 不能拿同一句话糊：那道是「你还没开」，这句是「你开了，是系统绑不动」。
 *
 * 实测形态：`W ActivityManager: bindService exceeded max service connection number per
 * process, callerApp:system intent:{cmp=com.meapet.mobile/.screen.ScreenRecognitionService}`
 * ——system_server 自己的每进程服务连接数占满了，任何新服务都绑不上，与本包无关。
 */
internal fun accessibilityBoundNotice(): String =
    "系统里这一格已经打开，但服务没绑上：不是你的设置问题，是系统侧绑不动它——" +
        "常见于开机久了服务连接数占满（这台机器上同时挂着不少无障碍与悬浮服务时尤其明显）。\n" +
        "可行的两步：重启一次手机；或在系统无障碍列表里把「梅尔识屏」关掉再打开一次。" +
        "仍不行就先关掉几个不用的无障碍服务，再回来开本服务。"

/**
 * 无障碍未授权时的指引，含 Android 13+「受限设置」那一步——非商店安装的包默认被这道闸挡住，
 * 不提它，照着走的人在系统无障碍页里根本找不到本服务（裁单 25：这一步要写在引导里）。
 */
internal fun accessibilityEnableNotice(): String =
    "识屏需要无障碍服务在场才能知道当前在哪个应用。去系统设置里启用「梅尔识屏 · 前台检测」。\n" +
        "找不到这一项？不是从应用商店装的包（adb 装的、文件管理器点开装的都算）在 Android 13 及以上默认被「受限设置」挡住：" +
        "先在无障碍页里允许本应用的受限设置（一般在右上角菜单里，或长按应用名），这个开关才会出现。"

// ── 折叠小节的现值摘要：收起时也要读得出"这一节现在是什么情形"，且只报现值不报许诺 ──

/** 图像通道：OCR 与识图两路各自的现值。 */
internal fun imageChannelSummary(state: SettingsUiState): String =
    (if (state.screenOcrEnabled) "OCR 已开" else "OCR 未开") + " · " +
        (if (state.screenVisionEnabled) "识图已开" else "识图未开")

/** 云端识图：走哪条支就说什么，「已选转发但没填模型」不冒充两模型支。 */
internal fun cloudVisionSummary(state: SettingsUiState): String = when {
    state.screenVisionChatModel -> "整屏直发聊天模型"
    state.screenVisionTwoModel && state.screenVisionModel.isNotBlank() ->
        "转发给 " + state.screenVisionModel
    state.screenVisionTwoModel -> "已选转发，但还没填识图模型"
    else -> "两条支都没选，暂不走云端"
}

/** 端侧识图：模型状态 + 那一路的开关。成本（10–30 秒）写在开关描述里，这里只报有没有。 */
internal fun localVisionSummary(state: SettingsUiState): String {
    val ready = state.smolVlmModelState is SmolVlmModelState.Ready
    return (if (ready) "模型已导入" else "模型未导入") + " · " +
        if (ready && state.screenLocalVisionEnabled) "本机看图已开" else "本机看图未开"
}

/** 周期看：关着就只说关，开着把节奏一起报出来。 */
internal fun autoTriggerSummary(state: SettingsUiState): String =
    if (!state.screenAutoTriggerEnabled) "关闭中"
    else "每 ${state.screenRecIntervalSec}±${state.screenRecJitterSec} 秒"

/**
 * 前台检测服务状态卡：三态读数 + 「去系统设置」跳转。
 *
 * 三档必须分开报，因为下一步动作不同：`ABSENT` 要人去开，`ENABLED_NOT_BOUND` 开了也没用
 * （系统绑不动），`BOUND` 才是真能读。
 */
@Composable
private fun ServiceStatusCard(
    state: ScreenRecognitionAccess.ServiceState,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val enabled = state != ScreenRecognitionAccess.ServiceState.ABSENT
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = when (state) {
                    ScreenRecognitionAccess.ServiceState.BOUND -> "前台检测：已启用"
                    ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND -> "前台检测：已启用，但没连上"
                    ScreenRecognitionAccess.ServiceState.ABSENT -> "前台检测：未启用"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = when (state) {
                    ScreenRecognitionAccess.ServiceState.BOUND ->
                        "无障碍服务在运行，能感知当前前台应用（仅取应用名，不读屏幕内容）"
                    ScreenRecognitionAccess.ServiceState.ENABLED_NOT_BOUND ->
                        accessibilityBoundNotice()
                    ScreenRecognitionAccess.ServiceState.ABSENT ->
                        accessibilityEnableNotice()
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                modifier = Modifier.padding(top = 4.dp)
            )
            if (!enabled) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenAccessibilitySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("去系统设置启用")
                }
            }
        }
    }
}

/**
 * Shizuku 授权状态卡（shizuku-support 第一步：只做授权入口与四态读数，不做任何特权操作）。
 *
 * 态是系统侧活读数（装没装/激活没激活/授权没授权都可能从外部变），不进 SettingsUiState：
 * 卡内自刷新——ON_RESUME（从 Shizuku 应用回来）+ rikka 的 binder 存活/授权结果回调。
 */
@Composable
private fun ShizukuStatusCard() {
    val context = LocalContext.current
    var shizukuState by remember { mutableStateOf(ShizukuAuth.state(context)) }
    // requestPermission 返回 false（被永久拒绝过）时的提示，成功路径走回调不用它
    var requestBlocked by remember { mutableStateOf(false) }

    val refresher = { shizukuState = ShizukuAuth.state(context) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val permListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            requestBlocked = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                shizukuState = ShizukuAuth.State.GRANTED
            } else {
                refresher()
            }
        }
        val receivedListener = Shizuku.OnBinderReceivedListener { refresher() }
        val deadListener = Shizuku.OnBinderDeadListener { refresher() }
        Shizuku.addRequestPermissionResultListener(permListener)
        Shizuku.addBinderReceivedListenerSticky(receivedListener)
        Shizuku.addBinderDeadListener(deadListener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresher()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(receivedListener)
            Shizuku.removeBinderDeadListener(deadListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = when (shizukuState) {
                    ShizukuAuth.State.NOT_INSTALLED -> "Shizuku：未安装"
                    ShizukuAuth.State.NOT_RUNNING -> "Shizuku：已安装，未激活"
                    ShizukuAuth.State.NO_PERMISSION -> "Shizuku：已激活，未授权"
                    ShizukuAuth.State.GRANTED -> "Shizuku：已授权（v${ShizukuAuth.version()}）"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = when (shizukuState) {
                    ShizukuAuth.State.NOT_INSTALLED ->
                        "想走 Shizuku 通道先安装 Shizuku（moe.shizuku.privileged.api）。" +
                            "没装也不影响：识屏照旧走无障碍。"
                    ShizukuAuth.State.NOT_RUNNING ->
                        "在 Shizuku 应用里用「无线调试」或 root 激活服务端。激活前识屏照旧走无障碍。"
                    ShizukuAuth.State.NO_PERMISSION ->
                        if (requestBlocked)
                            "授权请求被拒过——再到这里点一次不会弹窗，须去 Shizuku 应用里手动允许本应用。"
                        else
                            "允许后本应用才能经 Shizuku 执行 shell 级操作。第一步只交付授权面；" +
                                "自动拉起无障碍与替代通道的论证见推进文档，待拍板。"
                    ShizukuAuth.State.GRANTED ->
                        "授权已就位。本步只到「可以授权」为止——后续拿它做什么（自动启用无障碍/替代通道）待拍板。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                modifier = Modifier.padding(top = 4.dp)
            )
            if (shizukuState == ShizukuAuth.State.NO_PERMISSION) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { requestBlocked = !ShizukuAuth.requestPermission() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("请求授权")
                }
            }
        }
    }
}

/**
 * OCR 模型导入状态卡（图像通道 PP-OCRv4）。
 *
 * 与语音模型卡同形，但**只有本地导入**一条路（不做下载、不打进 APK）：det/rec/dict 三件
 * 由用户从本地 zip 导入。状态机 [PpOcrModelState]：未导入 / 导入中 / 已导入 / 错误。
 */
@Composable
private fun OcrModelCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importPpOcrModelZip(it) }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (val st = state.ppOcrModelState) {
                is PpOcrModelState.Ready -> {
                    Text("OCR 模型已导入", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "端侧识字模型就绪；截图仅在本地识别、不上传",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.deletePpOcrModel() }) {
                        Text("删除模型")
                    }
                }
                is PpOcrModelState.Importing -> {
                    Text("正在导入 OCR 模型…", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "正在解压资源包，请稍候",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is PpOcrModelState.Error -> {
                    Text("导入失败", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        st.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.launch(arrayOf("application/zip", "application/octet-stream")) }
                    ) { Text("重新导入") }
                }
                is PpOcrModelState.NotImported -> {
                    Text("OCR 模型未导入", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "端侧识字需 PP-OCRv4 模型（检测+识别+字典，约 15MB）。从本地 zip 导入，不下载、不打进应用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickZip.launch(arrayOf("application/zip", "application/octet-stream")) }
                    ) { Text("从本地导入") }
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════
//  黑名单：第三级页——已安装应用清单，反向勾选（勾选=可读，取消=排除）
// ═══════════════════════════════════════════════════

/**
 * 识屏黑名单页（第三级页，裁单：出厂为空、用户手动加）。
 *
 * **反向勾选**：每个可启动应用默认勾选＝可读；取消勾选＝加入黑名单（绝对不看）。
 * 这样"出厂为空"＝全部保持勾选，与「除黑名单外默认可读」的隐私现值一致。
 * 本应用自身不列进来（不该把自己排除）。
 */
@Composable
internal fun ScreenBlacklistPage(
    state: SettingsUiState,
    viewModel: SettingsViewModel
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.loadLaunchableApps() }
    val apps by viewModel.launchableApps.collectAsState()
    val loaded by viewModel.launchableAppsLoaded.collectAsState()
    val blacklist = state.screenRecBlacklist
    // 本应用自身不列进来（不该把自己排除）
    val visible = apps.filterNot { it.isSelf }
    // 可读列表只列未排除项；已排除的交给上方「已排除」一节管理，避免重复。
    val readableApps = visible.filterNot { it.packageName in blacklist }
    // 名字解析优先级：当前枚举到的 → 持久化 label 缓存 → 包名兜底
    val labelOf: (String) -> String = { pkg ->
        apps.find { it.packageName == pkg }?.label ?: state.screenRecBlacklistLabels[pkg] ?: pkg
    }

    Text(
        text = "下面是可读取的应用：把开关关掉＝排除进黑名单（桌宠对它绝不读取）。" +
            "已排除的应用列在上方「已排除」一节，可随时移除。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
        modifier = Modifier.padding(vertical = 8.dp)
    )

    // 已排除区——由持久化黑名单驱动，枚举失败也照常显示、可撤销
    if (blacklist.isNotEmpty()) {
        ExcludedSection(
            blacklist = blacklist,
            labelOf = labelOf,
            onRemove = { pkg, label -> viewModel.setAppExcluded(pkg, label, excluded = false) }
        )
    }

    when {
        // 还没枚举完：转圈占位
        !loaded -> Text(
            text = "加载中…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp)
        )

        // 枚举跑完却拿不到列表：多半是 ROM（如 MIUI）未授予「查看应用列表」权限，
        // 给引导 + 重试 + 跳转，而不是无限转圈。
        visible.isEmpty() -> BlacklistEmptyState(
            onRetry = { viewModel.loadLaunchableApps() },
            onOpenAppSettings = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        )

        // 正常：铺可读列表（外层已 verticalScroll，不能再套 LazyColumn，无限高会炸测量）
        else -> Column(Modifier.fillMaxWidth()) {
            readableApps.forEach { app ->
                BlacklistRow(
                    app = app,
                    readable = true,
                    onReadableChange = { readable ->
                        if (!readable) viewModel.setAppExcluded(app.packageName, app.label, excluded = true)
                    }
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 拿不到应用列表时的引导态：说明 + 「去权限设置」+「重新加载」。 */
@Composable
private fun BlacklistEmptyState(onRetry: () -> Unit, onOpenAppSettings: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = "没取到可启动应用列表",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "部分系统（如 MIUI）需先给本应用授予「查看应用列表」权限，才能读到已安装的应用。" +
                    "去应用信息页 → 权限管理 开启后，回来点「重新加载」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                Text("去应用权限设置")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                Text("重新加载")
            }
        }
    }
}

/** 已排除区：由持久化黑名单驱动，枚举失败也照常显示；每行一个「移除」。 */
@Composable
private fun ExcludedSection(
    blacklist: Set<String>,
    labelOf: (String) -> String,
    onRemove: (packageName: String, label: String) -> Unit
) {
    SectionTitle("已排除（${blacklist.size}）")
    Column(Modifier.fillMaxWidth()) {
        blacklist.sorted().forEach { pkg ->
            val label = labelOf(pkg)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pkg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = { onRemove(pkg, label) }) {
                    Text("移除")
                }
            }
        }
    }
}

/** 黑名单页的一行：图标 + 名称 + 包名 + 「识别」开关（开=可读、关=排除）。 */
@Composable
private fun BlacklistRow(
    app: InstalledApp,
    readable: Boolean,
    onReadableChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onReadableChange(!readable) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(app)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = readable,
            onCheckedChange = onReadableChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.background,
                uncheckedTrackColor = MaterialTheme.colorScheme.background,
            )
        )
    }
}

/** 应用图标位：以显示名首字做占位块（不为上百个应用长期持有 Drawable）。 */
@Composable
private fun AppIcon(app: InstalledApp) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = app.label.take(1),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
