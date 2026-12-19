/*
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.meapet.mobile.R
import com.meapet.mobile.core.CrashHandler

/**
 * 崩溃堆栈只读展示页（crash-stack-trace-activity，人裁 2026-12-17）。
 *
 * 常开（所有用户）、只读、手动返回：显示 [CrashHandler.EXTRA_STACKTRACE] 的完整堆栈，
 * 不自动重启、不绑定任何操作，用户看完按系统返回键或底部「返回」按钮退出。
 * 崩溃日志已由 [CrashHandler] 写入 cache/logs（进既有留存/导出链路），本页只负责当场呈现。
 *
 * 刻意用纯 View 而非 Compose：崩溃路径上组件越少越稳，避免 Compose 重组本身再次崩溃；
 * 且本页不读 AppContainer 任何状态（容器可能正是崩溃源），完全自包含。
 */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.crash_report_title)

        val stack = intent?.getStringExtra(CrashHandler.EXTRA_STACKTRACE).orEmpty()
            .ifBlank { getString(R.string.crash_report_no_stack) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(24, 24, 24, 24)
        }

        val label = TextView(this).apply {
            text = getString(R.string.crash_report_hint)
            setTextColor(Color.rgb(255, 200, 120))
            textSize = 15f
            setPadding(0, 0, 0, 16)
        }
        val stackView = TextView(this).apply {
            text = stack
            setTextColor(Color.rgb(220, 220, 220))
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)   // 用户可长按复制堆栈发给开发者
        }
        val back = Button(this).apply {
            text = getString(R.string.crash_report_back)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 24 }
            setOnClickListener { finish() }
        }

        val scroller = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(LinearLayout(this@CrashReportActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.TOP
                addView(label)
                addView(stackView)
            })
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        root.addView(scroller)
        root.addView(back)
        setContentView(root)
    }
}
