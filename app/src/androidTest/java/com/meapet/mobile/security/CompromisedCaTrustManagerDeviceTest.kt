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

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在设备上的应用进程里验证：平台信任库可能仍接受泄露链，但应用层必须拒绝。
 * 夹具是研究者公开的测试主机链（仅公钥证书，无私钥）。
 */
@RunWith(AndroidJUnit4::class)
class CompromisedCaTrustManagerDeviceTest {

    @Test
    fun appTrustManagerRejectsCompromisedChains() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (fixture in listOf(
            "emudhra/dv-g3b-chain.pem",
            "emudhra/dv-g3b-aaa-chain.pem"
        )) {
            val chain = loadChain(assets.open(fixture).bufferedReader().use { it.readText() })
            val platform = platformTrustManager()
            val platformAccepted = runCatching {
                platform.checkServerTrusted(chain, "ECDHE_ECDSA")
            }.isSuccess
            Log.i(TAG, "$fixture platformAccepted=$platformAccepted")

            val error = runCatching {
                CompromisedCaTrustManager(platform).checkServerTrusted(chain, "ECDHE_ECDSA")
            }.exceptionOrNull()

            assertTrue(
                "$fixture must be rejected by the app trust manager",
                error is CertificateException && error.message.orEmpty().contains("2026-10 eMudhra")
            )
        }
    }

    private fun loadChain(pem: String): Array<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        val beginMarker = "-----BEGIN CERTIFICATE-----"
        val endMarker = "-----END CERTIFICATE-----"
        val certs = mutableListOf<X509Certificate>()
        var cursor = 0
        while (true) {
            val begin = pem.indexOf(beginMarker, cursor)
            if (begin < 0) break
            val end = pem.indexOf(endMarker, begin)
            require(end >= 0) { "unterminated certificate" }
            val block = pem.substring(begin, end + endMarker.length)
            certs += factory.generateCertificate(
                ByteArrayInputStream(block.toByteArray())
            ) as X509Certificate
            cursor = end + endMarker.length
        }
        return certs.toTypedArray()
    }

    private fun platformTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance("X509")
        factory.init(null as KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private companion object {
        const val TAG = "CompromisedCaDeviceTest"
    }
}
