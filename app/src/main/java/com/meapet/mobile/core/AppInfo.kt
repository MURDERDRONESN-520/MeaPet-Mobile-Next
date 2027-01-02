/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.core

import android.content.Context
import com.meapet.mobile.BuildConfig

/**
 * 应用独特性标识信息的统一访问入口。
 *
 * 开发者名、仓库地址、交流群链接、联系邮箱、作者 B 站主页等均通过
 * [BuildConfig] 在构建时注入（来源为 local.properties），
 * 源码中不硬编码，便于开源分叉时替换为自己的信息。
 *
 * 注入缺失时回落到**本社区分支**的默认值——本发布线在本仓库，与上游签名证书不同，
 * 所以兜底不能指向 llz121517：那会把用户的问题导去上游，
 * 也让隐私策略把数据处理者署成别人（2026-11-05 裁「改作者」）。
 */
object AppInfo {

    private const val DEFAULT_VERSION = "1.0.0"

    /** 开发者名称。 */
    val devName: String = BuildConfig.DEV_NAME.ifBlank { "FlexiAtom" }

    /**
     * 代码仓库主页地址。
     *
     * 2026-12-27 随发布线搬家（人裁）：旧仓 mea-pet-mobile-fork-fo-pr 已在其 README 里
     * 自证废弃并指向新仓；本兜底随之换成 Next 线仓库，隐私政策的「联系我们」同吃这一注入。
     */
    val gitRepoUrl: String = BuildConfig.GIT_REPO_URL.ifBlank {
        "https://gitee.com/flexiatom/MeaPet-Mobile-Next"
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

    /** 联系邮箱（隐私政策「联系我们」入口之一）。 */
    val contactEmail: String = BuildConfig.CONTACT_EMAIL.ifBlank {
        "3685587367@qq.com"
    }

    /** 作者电话（关于页「复制作者电话」用；2026-12-27 人裁新增，分叉时按需替换或留空）。 */
    val authorPhone: String = BuildConfig.AUTHOR_PHONE.ifBlank {
        "18525515206"
    }

    /** 作者 B 站主页（关于页链接行与隐私政策「联系我们」共用同一注入）。 */
    val authorBilibiliUrl: String = BuildConfig.AUTHOR_BILIBILI_URL.ifBlank {
        "https://space.bilibili.com/3546846588832503"
    }

    /** 共同维护者 MURDERDRONESN 的 B 站主页（关于页链接行，2027-01 新增；分叉按需替换）。 */
    val author2BilibiliUrl: String = BuildConfig.AUTHOR2_BILIBILI_URL.ifBlank {
        "https://space.bilibili.com/3546740005276301"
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
