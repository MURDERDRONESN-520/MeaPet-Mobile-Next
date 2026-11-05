package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meapet.mobile.core.AppInfo

// ═══════════════════════════════════════════════════
//  隐私政策版本与日期
// ═══════════════════════════════════════════════════
// 硬编码在此而非 local.properties：修订政策必然改动本文件文案，版本号/日期随代码一起
// 提交，避免放配置里时漏改。
const val PRIVACY_POLICY_VERSION = "1.5"
const val PRIVACY_POLICY_EFFECTIVE_DATE = "2026-07-29"
const val PRIVACY_POLICY_UPDATE_DATE = "2026-11-05"

/**
 * 「数据导出与自动备份」小节：这一节的真值由应用自身的数据通道决定。
 */
@Composable
private fun PrivacyBackupSection(title: String) {
    PrivacySection(title) {
        PrivacyBullet("本应用不参与系统的自动备份与设备迁移：云备份、换机迁移都不会带走本应用的数据")
        PrivacyBullet("需要把数据带到另一台设备时，由你在「设置 → 数据与备份」里自行导出")
        PrivacyBullet("导出写成一个 zip 文件，保存位置由你在系统面板里选；整个过程不经过网络、不上传任何服务器")
        PrivacyBullet("包内内容按你的勾选：设置偏好（API 地址、模型名等）、对话历史、记忆、背景壁纸。" +
            "API Key、各类隐私授权标记与开发者选项不进包")
        PrivacyBullet("包以 AES-256 加密，口令完全由你设定、应用不做任何留存——口令遗失后包无法打开，" +
            "开发者不提供找回途径")
        PrivacyBullet("导出包由你自己保管。你把它复制到网盘、聊天工具等第三方之后，离开本机的范围由你决定")
        PrivacyBullet("导入会用包里的内容覆盖本机同类数据，执行前需逐项确认")
    }
}

/**
 * 共享的隐私政策正文内容（纯内容，不含任何外壳组件）。
 *
 * 供设置页的隐私政策子页使用。本应用不包含任何统计 SDK：
 * 政策声明不采集使用数据，并说明数据导出与自动备份的边界。
 */
@Composable
fun PrivacyPolicyContent() {
    PrivacyPolicyWithoutSdk()
}

/** 隐私政策全文：本应用不包含任何统计 SDK。 */
@Composable
private fun PrivacyPolicyWithoutSdk() {
    PrivacyHeader()

    PrivacySection("一、概述") {
        Text(
            "本隐私策略由 ${AppInfo.devName}（下称「开发者」）制定并生效，适用于 MeaPet（梅尔桌宠）应用。本应用未包含任何统计 SDK，不采集任何使用数据；读取屏幕内容的情形见第三节。本隐私策略说明应用的数据处理情况与你的权利。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    PrivacySection("二、数据处理") {
        PrivacyBullet("本应用未包含统计 SDK，不采集、不上报任何使用数据")
        PrivacyBullet("你的聊天、记忆与设置等数据仅存储于本机，不会上传")
        PrivacyBullet("屏幕内容（识屏）如何处理，见第三节")
    }

    PrivacySection("三、识屏（读取屏幕内容）") {
        PrivacyBullet("识屏总开关默认关闭。关闭时本应用不读取屏幕文字、不截取画面，与屏幕内容有关的处理一律不发生")
        PrivacyBullet("开启后，除你在「黑名单」里勾掉的应用外，前台应用的内容默认可被读取——黑名单是反向勾选，出厂不排除任何应用")
        PrivacyBullet("文本通道（经无障碍服务读前台窗口的节点文字，不截屏）：读到的文字会拼进发给你所选模型的消息，" +
            "并作为该消息存入本机的对话历史与记忆、随应用落盘，不是阅后即焚")
        PrivacyBullet("图像通道（独立子开关，默认关闭）：截取整屏画面后在本机识字。画面只留在内存里最近 5 帧的环形缓冲，" +
            "应用被杀即消失，不写文件、不进日志导出；识别出的文字与文本通道同样进对话历史")
        PrivacyBullet("本地识图（独立子开关，默认关闭）：画面交给本机内的大模型生成一句描述。画面本身不出设备；生成的是文本，会随消息发出")
        PrivacyBullet("云端视觉（独立子开关，默认关闭）：把整屏画面压缩编码后发送到你自行配置的接口地址。" +
            "这是本应用唯一会让屏幕画面离开设备的通道，开启它意味着画面内容交给你自己选的那个服务")
        PrivacyBullet("本应用不绕过系统的受保护窗口标记，也没有持续录屏：读屏只在被触发、或在你设定的周期上「看一眼」，不产生视频")
        PrivacyBullet("无障碍服务与截屏授权都由系统授予，你可以随时收回；收回后本应用读不到任何屏幕内容")
        PrivacyBullet("存入本机的屏幕文字随对话保存，清除对话即一并删除；「清除对话」之外你也可以清除应用数据")
    }

    PrivacyBackupSection("四、数据导出与自动备份")

    PrivacySection("五、你的权利") {
        PrivacyBullet("你可以随时清除应用数据，以删除本地保存的配置与记录")
    }

    PrivacySection("六、联系我们") {
        Text(
            "本隐私策略主体为 ${AppInfo.devName}。如有任何关于隐私与数据处理的疑问，可通过代码仓库（${AppInfo.gitRepoUrl}）Issues 联系开发者。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 隐私政策头部：版本、生效时间与修订时间（共享 [PRIVACY_POLICY_VERSION] 等常量）。
 */
@Composable
private fun PrivacyHeader() {
    Column(
        modifier = Modifier.padding(bottom = 8.dp)
    ) {
        Text(
            "版本：${PRIVACY_POLICY_VERSION}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "生效时间：${PRIVACY_POLICY_EFFECTIVE_DATE}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "修订时间：${PRIVACY_POLICY_UPDATE_DATE}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 隐私政策小节标题。
 */
@Composable
private fun PrivacySection(
    title: String,
    content: @Composable () -> Unit
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
    )
    content()
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
        modifier = Modifier.padding(top = 12.dp)
    )
}

/**
 * 隐私政策 bullet 条目。
 */
@Composable
private fun PrivacyBullet(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}
