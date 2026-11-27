package com.meapet.mobile.core

import android.content.Context
import com.meapet.mobile.BuildConfig

/**
 * 应用独特性标识信息的统一访问入口。
 *
 * 开发者名、仓库地址、交流群链接等均通过
 * [BuildConfig] 在构建时注入（来源为 local.properties），
 * 源码中不硬编码，便于开源分叉时替换为自己的信息。
 *
 * 注入缺失时回落到**本社区分支**的默认值——本发布线在本仓库、与上游并行维护且签名证书不同，
 * 所以兜底不能指向 llz121517：那会把用户的问题导去另一条发布线，
 * 也让隐私策略把数据处理者署成别人（2026-11-05 裁「改作者」）。
 */
object AppInfo {

    private const val DEFAULT_VERSION = "1.0.0"

    /** 开发者名称。 */
    val devName: String = BuildConfig.DEV_NAME.ifBlank { "FlexiAtom" }

    /** 代码仓库主页地址。 */
    val gitRepoUrl: String = BuildConfig.GIT_REPO_URL.ifBlank {
        "https://gitee.com/flexiatom/mea-pet-mobile-fork-fo-pr"
    }

    /**
     * 交流 QQ 群地址。
     *
     * 这一个**不随仓库搬家**：群归本社区版维护者所有，上游作者已不在群里
     * （用户 2026-11-05 原话），所以看着像上游留下的值也不是要改掉的遗漏。
     */
    val qqGroupUrl: String = BuildConfig.QQ_GROUP_URL.ifBlank {
        "https://qm.qq.com/q/pD9vpN6zKg"
    }

    /** 从 PackageManager 读取当前 versionName（失败回退默认）。 */
    fun readVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: DEFAULT_VERSION
    } catch (_: Exception) {
        DEFAULT_VERSION
    }

    /** 从 PackageManager 读取当前 versionCode（覆盖升级判定用；失败回退 0＝当没升过级）。 */
    fun readVersionCode(context: Context): Int = try {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    } catch (_: Exception) {
        0
    }
}
