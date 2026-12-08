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

import java.io.ByteArrayInputStream
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompromisedCaTrustManagerTest {

    @Test
    fun chainThroughEmSignRoot_isRejected() {
        assertRejected("/emudhra/dv-g3b-chain.pem")
    }

    @Test
    fun aaaCrossSignedChain_isRejectedByTheSameKey() {
        assertRejected("/emudhra/dv-g3b-aaa-chain.pem")
    }

    @Test
    fun leafWithoutCompromisedCa_isDelegated() {
        val delegate = AcceptingTrustManager()
        val manager = CompromisedCaTrustManager(delegate)

        manager.checkServerTrusted(arrayOf(loadChain("/emudhra/dv-g3b-chain.pem").first()), "ECDHE_ECDSA")

        assertTrue("非黑名单链必须交给平台判断", delegate.called)
    }

    private fun assertRejected(fixture: String) {
        val manager = CompromisedCaTrustManager(AcceptingTrustManager())
        val error = assertThrows(CertificateException::class.java) {
            manager.checkServerTrusted(loadChain(fixture), "ECDHE_ECDSA")
        }
        assertTrue(error.message.orEmpty().contains("2026-10 eMudhra"))
    }

    private fun loadChain(fixture: String): Array<X509Certificate> {
        val pem = checkNotNull(javaClass.getResourceAsStream(fixture)) { "missing $fixture" }
            .bufferedReader()
            .use { it.readText() }
        val factory = CertificateFactory.getInstance("X.509")
        val beginMarker = "-----BEGIN CERTIFICATE-----"
        val endMarker = "-----END CERTIFICATE-----"
        val certs = mutableListOf<X509Certificate>()
        var cursor = 0
        while (true) {
            val begin = pem.indexOf(beginMarker, cursor)
            if (begin < 0) break
            val end = pem.indexOf(endMarker, begin)
            require(end >= 0) { "unterminated certificate in $fixture" }
            val block = pem.substring(begin, end + endMarker.length)
            certs += factory.generateCertificate(
                ByteArrayInputStream(block.toByteArray())
            ) as X509Certificate
            cursor = end + endMarker.length
        }
        return certs.toTypedArray()
    }

    private class AcceptingTrustManager : X509TrustManager {
        var called = false

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            called = true
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
