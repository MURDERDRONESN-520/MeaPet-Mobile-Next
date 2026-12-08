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

package com.meapet.mobile.security

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 在平台信任库之上拒绝本次 eMudhra 泄露事件涉及的中间证书链。
 *
 * 应用允许用户自填 API 端点，按域名做 pin 会直接破坏自定义端点，因此这里不改信任源，
 * 只把“平台说可信”降级为必要条件：链中只要出现泄露的中间证书公钥就拒绝。
 * 不依赖 Google Play Services 的动态阻断，也不依赖设备系统补丁级别。
 */
internal class CompromisedCaTrustManager(
    private val delegate: X509TrustManager
) : X509TrustManager {

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        delegate.checkClientTrusted(chain, authType)

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        chain.forEach { cert ->
            if (cert.spkiSha256() in COMPROMISED_SPKI_SHA256) {
                throw CertificateException(
                    "TLS chain contains a CA compromised in the 2026-10 eMudhra incident: " +
                        cert.subjectX500Principal.name
                )
            }
        }
        delegate.checkServerTrusted(chain, authType)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.getAcceptedIssuers()

    companion object {
        /** 可跨 Ktor 客户端复用；平台信任库本身是线程安全的。 */
        val shared: X509TrustManager by lazy {
            CompromisedCaTrustManager(platformTrustManager())
        }

        // 8 张泄露中间证书的公钥 SHA-256。每把钥匙有两张交叉签名证书，
        // 因此这 8 个哈希覆盖事件公开的全部 16 张证书（DV/OV/EV TLS G3B/G3C、
        // OV CS G3B/G3C）。按公钥而非证书指纹匹配，交叉签名换发不影响命中。
        private val COMPROMISED_SPKI_SHA256 = setOf(
            "ebed6475c2c2d80fcb199f3fe8dd6e6b3ce60b77eb15d4e42c3dec0c6f5b5105", // EM DV TLS CA - G3B
            "43bffa19d6ef651451f6841e019931e96f6f2eaeff28ab4b6f1ce4576de2717b", // EM OV TLS CA - G3B
            "e0254c7fcdc265e2f0f8a428dabb75ab4ae039b4872d62f5ee57f0877d5a8a41", // EM EV TLS CA - G3B
            "49dd353dc2b919a3770645117d0e60c16115e7d1bc259eefe734b00ea434fe5f", // EM DV TLS CA - G3C
            "63ecefee431d49523bc1136c4e72d0206a477086caf606cd5cf025686c109cf8", // EM OV TLS CA - G3C
            "5c0660a2b164910d8ff589c18e14552e9e0ec237dcefe2cb736d41a4811f81a0", // EM EV TLS CA - G3C
            "ec4ffa1ad0ac88081314b7aaffef6a91f97cd57291bb5ba686c5415f5eb4f6b6", // EM OV CS CA - G3B
            "92c063d67e8f14db71d288e11266ffdaf69cbf115f7bab14f3bc2f68d25e0e30"  // EM OV CS CA - G3C
        )

        private fun platformTrustManager(): X509TrustManager {
            val factory = TrustManagerFactory.getInstance("X509")
            factory.init(null as KeyStore?)
            return factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
                ?: throw IllegalStateException("Platform has no X509TrustManager")
        }
    }
}

private fun X509Certificate.spkiSha256(): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
    return buildString(digest.size * 2) {
        digest.forEach { append("%02x".format(it.toInt() and 0xff)) }
    }
}
