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

import com.meapet.mobile.R
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * 值级密文（API Key 一路，09:40 覆盖裁）：`k1:` + base64(iv | 密文+GCM tag)。
 *
 * 值自描述——读侧不查开关，解不开才报密钥档；明文值原样进出，
 * 迁移编排因此可以对同一个键反复调 encode 而不出双.wrap。
 * 诚实边界：DataStore 的 protobuf 文件本体仍明文，本案裁的是"密钥值不落明文"。
 */
object ValueCipher {

    /**
     * 对象单例不持 Context，文案解析由 AppContainer init 注入（i18n L3 批 E，同 PetFormLoadFailure）。
     * 解密链在接线前不可达；未注入即抛说明接线缺失，不静默回退中文。
     */
    @Volatile
    var resolve: ((res: Int, args: Array<out Any?>) -> String)? = null

    private fun text(res: Int, vararg args: Any?): String =
        resolve?.invoke(res, args) ?: error("ValueCipher.resolve not injected")

    private const val PREFIX = "k1:"

    fun isEncoded(value: String): Boolean = value.startsWith(PREFIX)

    /** 已带前缀原样返回（幂等）；开关键写侧与迁移共用。 */
    fun encode(plain: String, provider: DataKeyProvider): String {
        if (plain.isEmpty() || isEncoded(plain)) return plain
        val cipher = provider.encryptCipher()
        val body = cipher.iv + cipher.doFinal(plain.encodeToByteArray())
        return PREFIX + Base64.getEncoder().encodeToString(body)
    }

    /** 无前缀=明文时代存量，原样返回；带前缀但解不开抛 [KeyUnavailableException]（不静默吞值）。 */
    fun decode(value: String, provider: DataKeyProvider): String {
        if (!isEncoded(value)) return value
        val body = runCatching { Base64.getDecoder().decode(value.removePrefix(PREFIX)) }
            .getOrElse { throw CorruptCiphertextException(text(R.string.value_cipher_base64_invalid), it) }
        if (body.size < AesGcmEngine.IV_BYTES + AesGcmEngine.TAG_BYTES) {
            throw CorruptCiphertextException(text(R.string.value_cipher_too_short_fmt, body.size))
        }
        val iv = body.copyOfRange(0, AesGcmEngine.IV_BYTES)
        val payload = body.copyOfRange(AesGcmEngine.IV_BYTES, body.size)
        val plain = try {
            provider.decryptCipher(iv).doFinal(payload)
        } catch (badTag: AEADBadTagException) {
            throw KeyUnavailableException(text(R.string.value_cipher_tag_mismatch), badTag)
        } catch (still: Exception) {
            if (!provider.keyExists()) throw KeyUnavailableException(text(R.string.value_cipher_key_absent), still)
            throw CorruptCiphertextException(text(R.string.value_cipher_decrypt_unexpected_fmt, still.javaClass.simpleName), still)
        }
        return plain.decodeToString()
    }
}
