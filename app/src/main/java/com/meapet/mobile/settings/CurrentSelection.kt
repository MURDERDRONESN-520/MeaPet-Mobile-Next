package com.meapet.mobile.settings

import com.meapet.mobile.client.model.ProtocolKind

/**
 * 「当前选择」完整快照（兼容层/统一接口的唯一写入形状）。
 *
 * 五字段缺一不可——写入必须整体构造本对象经 [SettingsManager.writeCurrentSelection] 一次写全，
 * 从编译期杜绝"只写其中一维"造成的状态错配（此前单键 setApiKey/setApiUrl/setModel 各自写、
 * 与 syncLegacyMirror 混用，曾导致 api_url/protocol/effort 不同步）。
 *
 * key 是解码后的明文（写入时由 SettingsManager 按加密口径编码）；model 是完整 id（可含 `/`）；
 * effort 是 wire 发送值（空串=不发送/默认不思考）。
 */
data class CurrentSelection(
    val apiKey: String,
    val apiUrl: String,
    val model: String,
    val protocol: ProtocolKind,
    val effort: String = "",
)
