package com.agentforge.common;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CryptoUtil 单元测试，覆盖 AES-256-GCM 加密/解密的核心场景。
 *
 * <p>测试维度：
 * <ul>
 *   <li>加密-解密往返：明文加密后能正确解密还原</li>
 *   <li>密文不可逆：相同明文多次加密的密文不同（IV 随机）</li>
 *   <li>空值处理：null 和空字符串的行为</li>
 *   <li>密文篡改检测：修改密文后解密应失败（GCM auth tag 校验）</li>
 *   <li>密钥长度校验：不足 32 字节的密钥应抛异常</li>
 *   <li>Base64 编解码：Base64 格式的加密/解密</li>
 * </ul>
 */
class CryptoUtilTest {

    /** 测试用 AES 密钥（恰好 32 字节） */
    private static final String TEST_KEY = "test-aes-key-must-be-32-chars-long!!";

    private CryptoUtil cryptoUtil;

    @BeforeEach
    void setUp() {
        cryptoUtil = new CryptoUtil(TEST_KEY);
    }

    @Test
    @DisplayName("加密-解密往返：普通明文应能正确还原")
    void encryptDecrypt_roundTrip_shouldRestoreOriginal() {
        String plainText = "sk-abc123-this-is-a-llm-api-key";

        byte[] encrypted = cryptoUtil.encrypt(plainText);
        String decrypted = cryptoUtil.decrypt(encrypted);

        assertEquals(plainText, decrypted, "解密后的明文应与原始明文一致");
    }

    @Test
    @DisplayName("加密-解密往返：中文明文应能正确还原")
    void encryptDecrypt_chineseText_shouldRestoreOriginal() {
        String plainText = "这是一个中文API密钥-智谱GLM-4";

        byte[] encrypted = cryptoUtil.encrypt(plainText);
        String decrypted = cryptoUtil.decrypt(encrypted);

        assertEquals(plainText, decrypted, "中文明文应能正确加密解密");
    }

    @Test
    @DisplayName("加密-解密往返：空字符串应能正确还原")
    void encryptDecrypt_emptyString_shouldRestoreOriginal() {
        String plainText = "";

        byte[] encrypted = cryptoUtil.encrypt(plainText);
        String decrypted = cryptoUtil.decrypt(encrypted);

        assertEquals(plainText, decrypted, "空字符串应能正确加密解密");
    }

    @Test
    @DisplayName("相同明文多次加密的密文应不同（IV 随机）")
    void encrypt_samePlainTextTwice_shouldProduceDifferentCipher() {
        String plainText = "sk-same-api-key";

        byte[] encrypted1 = cryptoUtil.encrypt(plainText);
        byte[] encrypted2 = cryptoUtil.encrypt(plainText);

        assertFalse(Arrays.equals(encrypted1, encrypted2),
                "相同明文加密两次应产生不同密文（IV 随机）");

        // 但两者都能正确解密
        assertEquals(plainText, cryptoUtil.decrypt(encrypted1));
        assertEquals(plainText, cryptoUtil.decrypt(encrypted2));
    }

    @Test
    @DisplayName("密文长度应为 IV(12) + 明文长度 + auth tag(16)")
    void encrypt_cipherLengthShouldIncludeIvAndAuthTag() {
        String plainText = "12345678";  // 8 字节明文
        byte[] plainBytes = plainText.getBytes(StandardCharsets.UTF_8);

        byte[] encrypted = cryptoUtil.encrypt(plainText);

        // IV(12) + 明文(8) + auth tag(16) = 36
        int expectedLength = 12 + plainBytes.length + 16;
        assertEquals(expectedLength, encrypted.length,
                "密文长度应为 IV(12) + 明文长度 + auth tag(16)");
    }

    @Test
    @DisplayName("密文篡改后解密应失败（GCM auth tag 校验）")
    void decrypt_tamperedCipher_shouldThrowCryptoError() {
        String plainText = "sk-original-api-key";
        byte[] encrypted = cryptoUtil.encrypt(plainText);

        // 篡改密文最后一个字节
        encrypted[encrypted.length - 1] ^= 0x01;

        BusinessException ex = assertThrows(BusinessException.class,
                () -> cryptoUtil.decrypt(encrypted));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode(),
                "密文被篡改应抛出 CRYPTO_ERROR");
    }

    @Test
    @DisplayName("IV 部分篡改后解密应失败")
    void decrypt_tamperedIv_shouldThrowCryptoError() {
        String plainText = "sk-original-api-key";
        byte[] encrypted = cryptoUtil.encrypt(plainText);

        // 篡改 IV 的第一个字节
        encrypted[0] ^= 0x01;

        BusinessException ex = assertThrows(BusinessException.class,
                () -> cryptoUtil.decrypt(encrypted));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode(),
                "IV 被篡改应抛出 CRYPTO_ERROR");
    }

    @Test
    @DisplayName("加密 null 明文应抛出 CRYPTO_ERROR")
    void encrypt_nullPlainText_shouldThrowCryptoError() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> cryptoUtil.encrypt(null));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode());
    }

    @Test
    @DisplayName("解密 null 密文应抛出 CRYPTO_ERROR")
    void decrypt_nullCipher_shouldThrowCryptoError() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> cryptoUtil.decrypt(null));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode());
    }

    @Test
    @DisplayName("解密长度不足 12 字节的密文应抛出 CRYPTO_ERROR")
    void decrypt_shortCipher_shouldThrowCryptoError() {
        byte[] tooShort = new byte[]{1, 2, 3};

        BusinessException ex = assertThrows(BusinessException.class,
                () -> cryptoUtil.decrypt(tooShort));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode());
    }

    @Test
    @DisplayName("密钥配置为空应抛出 CRYPTO_ERROR")
    void constructor_emptyKey_shouldThrowCryptoError() {
        assertThrows(BusinessException.class, () -> new CryptoUtil(""));
        assertThrows(BusinessException.class, () -> new CryptoUtil(null));
    }

    @Test
    @DisplayName("密钥配置不足 32 字节应抛出 CRYPTO_ERROR")
    void constructor_shortKey_shouldThrowCryptoError() {
        String shortKey = "too-short-key";

        BusinessException ex = assertThrows(BusinessException.class,
                () -> new CryptoUtil(shortKey));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode());
    }

    @Test
    @DisplayName("Base64 加密-解密往返应正确还原")
    void encryptDecryptBase64_roundTrip_shouldRestoreOriginal() {
        String plainText = "sk-base64-test-api-key-xyz";

        String base64Cipher = cryptoUtil.encryptToBase64(plainText);
        String decrypted = cryptoUtil.decryptFromBase64(base64Cipher);

        assertEquals(plainText, decrypted, "Base64 加密解密应正确还原");
    }

    @Test
    @DisplayName("不同密钥加密的密文无法互相解密")
    void decrypt_withDifferentKey_shouldThrowCryptoError() {
        String plainText = "sk-cross-key-test";
        byte[] encrypted = cryptoUtil.encrypt(plainText);

        // 用不同密钥创建另一个 CryptoUtil
        CryptoUtil anotherCrypto = new CryptoUtil("another-32-char-aes-key-for-test!!");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> anotherCrypto.decrypt(encrypted));
        assertEquals(ErrorCode.CRYPTO_ERROR, ex.getErrorCode(),
                "不同密钥加密的密文无法用另一个密钥解密");
    }
}
