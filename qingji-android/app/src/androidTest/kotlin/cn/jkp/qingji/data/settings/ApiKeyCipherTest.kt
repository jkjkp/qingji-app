package cn.jkp.qingji.data.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ApiKeyCipherTest {
    // 每个用例独立别名，避免复用设备上真实密钥。
    private fun cipher() = ApiKeyCipher("test_alias_${UUID.randomUUID()}")

    @Test fun encryptsAndDecryptsWithoutStoringPlaintext() {
        val cipher = cipher()
        val stored = cipher.encrypt("sk-test-1234567890")
        assertEquals("sk-test-1234567890", cipher.decrypt(stored))
        assertFalse(stored.contains("sk-test-1234567890"))
        // 随机 IV：同一明文两次密文不同。
        assertNotEquals(stored, cipher.encrypt("sk-test-1234567890"))
    }

    @Test fun returnsNullForTamperedOrForeignCiphertext() {
        val cipher = cipher()
        val stored = cipher.encrypt("sk-test")
        assertNull(cipher.decrypt(stored.dropLast(6) + "AAAAAA"))
        assertNull(cipher.decrypt("not-base64!"))
        // 换别名等于换密钥，旧密文按未配置处理，不抛异常。
        assertNull(cipher().decrypt(stored))
    }
}
