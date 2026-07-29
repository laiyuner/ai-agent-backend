package com.agentforge.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM 加密工具，用于加密存储 LLM API Key 等敏感数据。
 *
 * <p>加密算法：AES/GCM/NoPadding
 * <ul>
 *   <li>密钥长度：256 位（32 字节），从配置 {@code agentforge.crypto.aes-key} 取前 32 字节</li>
 *   <li>IV（初始化向量）：12 字节，每次加密随机生成，附在密文前部</li>
 *   <li>认证标签（auth tag）：16 字节，GCM 模式自带，防篡改</li>
 *   <li>密文格式：[12 字节 IV][密文 + 16 字节 auth tag]，整体作为 byte[] 返回</li>
 * </ul>
 *
 * <p>使用场景：
 * <ul>
 *   <li>LLM Provider 配置时加密 API Key，存储到 {@code llm_provider_config.api_key_encrypted}（BYTEA）</li>
 *   <li>读取时解密还原为明文，供 Python Runtime 调用 LLM API 使用</li>
 * </ul>
 *
 * <p>线程安全：{@link Cipher} 实例不在方法间共享，每次调用都新建，因此本工具类线程安全。
 */
@Slf4j
@Component
public class CryptoUtil {

    /** AES 密钥长度（字节），256 位 */
    private static final int KEY_LENGTH_BYTES = 32;

    /** GCM 模式 IV 长度（字节），12 字节是 GCM 推荐值 */
    private static final int IV_LENGTH_BYTES = 12;

    /** GCM 认证标签长度（位），128 位 */
    private static final int GCM_AUTH_TAG_LENGTH_BITS = 128;

    /** 加密算法完整字符串 */
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    /** 密钥算法 */
    private static final String KEY_ALGORITHM = "AES";

    /** 安全随机数生成器，用于生成 IV */
    private final SecureRandom secureRandom = new SecureRandom();

    /** AES 密钥的 SecretKeySpec，启动时从配置字符串派生 */
    private final SecretKeySpec secretKey;

    /**
     * 构造 CryptoUtil，从配置读取 AES 密钥并派生 SecretKeySpec。
     *
     * <p>密钥派生规则：取配置字符串的 UTF-8 字节前 32 字节作为 AES-256 密钥。
     * 如果配置字符串不足 32 字节，抛出 {@link BusinessException}（CRYPTO_ERROR）。
     *
     * @param aesKeyConfig AES 密钥配置字符串，来自 {@code agentforge.crypto.aes-key}
     * @throws BusinessException 当密钥配置为空或长度不足 32 字节时
     */
    public CryptoUtil(@Value("${agentforge.crypto.aes-key}") String aesKeyConfig) {
        if (aesKeyConfig == null || aesKeyConfig.isBlank()) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR,
                    "AES 密钥配置为空，请检查 agentforge.crypto.aes-key 配置");
        }

        byte[] keyBytes = aesKeyConfig.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < KEY_LENGTH_BYTES) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR,
                    "AES 密钥长度不足 32 字节，当前长度：" + keyBytes.length);
        }

        // 取前 32 字节作为 AES-256 密钥
        this.secretKey = new SecretKeySpec(
                Arrays.copyOf(keyBytes, KEY_LENGTH_BYTES), KEY_ALGORITHM);

        log.info("CryptoUtil 初始化成功，AES-256-GCM 密钥已加载");
    }

    /**
     * 加密明文字符串。
     *
     * <p>加密流程：
     * <ol>
     *   <li>生成 12 字节随机 IV</li>
     *   <li>用 AES/GCM/NoPadding 加密明文，密文后附 16 字节 auth tag</li>
     *   <li>输出格式：[12 字节 IV][密文 + auth tag]</li>
     * </ol>
     *
     * @param plainText 待加密的明文
     * @return 加密后的字节数组（IV + 密文 + auth tag），可直接存入 BYTEA 列
     * @throws BusinessException 当加密失败时
     */
    public byte[] encrypt(String plainText) {
        if (plainText == null) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR, "待加密的明文不能为 null");
        }

        try {
            // 生成随机 IV
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            // 初始化加密 Cipher
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_AUTH_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec);

            // 加密明文
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            // 拼接 IV + 密文
            byte[] encrypted = new byte[IV_LENGTH_BYTES + cipherText.length];
            System.arraycopy(iv, 0, encrypted, 0, IV_LENGTH_BYTES);
            System.arraycopy(cipherText, 0, encrypted, IV_LENGTH_BYTES, cipherText.length);

            return encrypted;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AES 加密失败", e);
            throw new BusinessException(ErrorCode.CRYPTO_ERROR, "AES 加密失败");
        }
    }

    /**
     * 解密字节数组，还原为明文字符串。
     *
     * <p>解密流程：
     * <ol>
     *   <li>从密文前 12 字节提取 IV</li>
     *   <li>用 AES/GCM/NoPadding 解密剩余部分（密文 + auth tag）</li>
     *   <li>auth tag 校验失败会抛 AEADBadTagException，表示密文被篡改或密钥不匹配</li>
     * </ol>
     *
     * @param encrypted 加密后的字节数组（IV + 密文 + auth tag）
     * @return 解密后的明文字符串
     * @throws BusinessException 当解密失败、密文被篡改或密钥不匹配时
     */
    public String decrypt(byte[] encrypted) {
        if (encrypted == null) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR, "待解密的密文不能为 null");
        }
        if (encrypted.length < IV_LENGTH_BYTES) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR,
                    "密文长度不足，至少需要 " + IV_LENGTH_BYTES + " 字节 IV");
        }

        try {
            // 提取 IV
            byte[] iv = Arrays.copyOf(encrypted, IV_LENGTH_BYTES);
            // 提取密文（含 auth tag）
            byte[] cipherText = Arrays.copyOfRange(encrypted, IV_LENGTH_BYTES, encrypted.length);

            // 初始化解密 Cipher
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_AUTH_TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameterSpec);

            // 解密
            byte[] plainBytes = cipher.doFinal(cipherText);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AES 解密失败", e);
            throw new BusinessException(ErrorCode.CRYPTO_ERROR, "AES 解密失败，密文可能被篡改或密钥不匹配");
        }
    }

    /**
     * 加密明文并返回 Base64 编码字符串，便于在 JSON 或日志中传输。
     *
     * @param plainText 待加密的明文
     * @return Base64 编码的密文（含 IV）
     * @throws BusinessException 当加密失败时
     */
    public String encryptToBase64(String plainText) {
        return Base64.getEncoder().encodeToString(encrypt(plainText));
    }

    /**
     * 从 Base64 编码字符串解密，还原为明文字符串。
     *
     * @param base64Cipher Base64 编码的密文（含 IV）
     * @return 解密后的明文字符串
     * @throws BusinessException 当解密失败时
     */
    public String decryptFromBase64(String base64Cipher) {
        if (base64Cipher == null) {
            throw new BusinessException(ErrorCode.CRYPTO_ERROR, "Base64 密文不能为 null");
        }
        return decrypt(Base64.getDecoder().decode(base64Cipher));
    }
}
