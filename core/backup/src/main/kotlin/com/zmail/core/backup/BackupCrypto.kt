package com.zmail.core.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupDecryptionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Passphrase-derived E2E encrypted backup format (`.zmailbak`).
 *
 * Binary layout (37-byte header authenticated as AES-GCM AAD):
 * - Bytes 0..3   : Magic `"ZMBK"`
 * - Byte  4      : Format version (`0x01`)
 * - Bytes 5..8   : PBKDF2-HMAC-SHA256 iterations (big-endian int, default 210,000)
 * - Bytes 9..24  : Salt (16 bytes)
 * - Bytes 25..36 : GCM IV (12 bytes)
 * - Bytes 37..   : AES-256-GCM ciphertext + 128-bit tag of GZIP-compressed JSON payload
 */
object BackupCrypto {
    private val MAGIC = "ZMBK".toByteArray(StandardCharsets.US_ASCII)
    private const val LEGACY_FORMAT_VERSION: Byte = 0x01
    private const val FORMAT_VERSION: Byte = 0x02
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val HEADER_LEN = 4 + 1 + 4 + SALT_LEN + IV_LEN // 37
    private const val GCM_TAG_BITS = 128
    const val DEFAULT_ITERATIONS = 210_000
    const val MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024 // 64 MiB anti-zip-bomb cap

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val random = SecureRandom()

    fun encrypt(
        payload: ZmailBackupPayload,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(passphrase.length >= 6) { "备份加密口令至少需要 6 个字符" }
        require(iterations >= 1000) { "迭代次数无效" }

        val jsonBytes = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        val compressed = gzip(jsonBytes)

        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }

        val header = ByteBuffer.allocate(HEADER_LEN)
            .put(MAGIC)
            .put(FORMAT_VERSION)
            .putInt(iterations)
            .put(salt)
            .put(iv)
            .array()

        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(compressed)

        return ByteArray(header.size + ciphertext.size).apply {
            System.arraycopy(header, 0, this, 0, header.size)
            System.arraycopy(ciphertext, 0, this, header.size, ciphertext.size)
        }
    }

    fun decrypt(bytes: ByteArray, passphrase: String): ZmailBackupPayload {
        if (bytes.size <= HEADER_LEN + 16) {
            throw BackupDecryptionException("备份文件损坏或格式无效")
        }
        val header = bytes.copyOfRange(0, HEADER_LEN)
        val buf = ByteBuffer.wrap(header)
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(MAGIC)) {
            throw BackupDecryptionException("非有效的 Mailtavi lite 备份文件")
        }
        val version = buf.get()
        if (version != LEGACY_FORMAT_VERSION && version != FORMAT_VERSION) {
            throw BackupDecryptionException("不支持的备份格式版本: $version")
        }
        val iterations = buf.getInt()
        if (iterations < 1000 || iterations > 2_000_000) {
            throw BackupDecryptionException("备份文件参数异常")
        }
        val salt = ByteArray(SALT_LEN).also { buf.get(it) }
        val iv = ByteArray(IV_LEN).also { buf.get(it) }
        val ciphertext = bytes.copyOfRange(HEADER_LEN, bytes.size)

        val compressed = try {
            val key = deriveKey(passphrase, salt, iterations)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw BackupDecryptionException("口令错误或备份文件已被篡改", e)
        }

        val jsonText = try {
            String(gunzip(compressed), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            throw BackupDecryptionException("备份内容解压失败", e)
        }
        return try {
            json.decodeFromString<ZmailBackupPayload>(jsonText)
        } catch (e: Exception) {
            throw BackupDecryptionException("备份数据结构解析失败", e)
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = factory.generateSecret(spec).encoded
            SecretKeySpec(derived, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun gzip(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(raw) }
        return out.toByteArray()
    }

    private fun gunzip(compressed: ByteArray): ByteArray {
        GZIPInputStream(ByteArrayInputStream(compressed)).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw BackupDecryptionException("备份解压体积超出安全上限 (64 MB)")
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }
}
