-- =====================================================================
-- V1.9.0 LLM 供应商免密钥支持（keyless）+ Ollama 种子
-- ---------------------------------------------------------------------
-- 背景：
--   1) 连接测试通用化：测试协议从"仅 zhipu 特判"改为标准 OpenAI 兼容探测
--      （POST {baseUrl}/chat/completions），任意供应商均可测试；
--   2) 免 Key 供应商支持：Ollama 等本地服务不校验 API Key，
--      此前需要用户填占位符密钥 hack 穿过"三项必填"校验。
--      本迁移为 llm_provider_config 增加 keyless 标志列：
--      keyless=TRUE 的供应商允许密钥为空——Java 执行引擎在密列为空时
--      以占位符（"keyless"）下发 gRPC（OpenAI 兼容协议要求 api_key 非空，
--      Ollama 忽略该值）；Python Runtime 无感知，保持三项必填零知识不变。
-- =====================================================================

-- 1) 免密钥标志列
ALTER TABLE llm_provider_config
    ADD COLUMN keyless BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN llm_provider_config.keyless IS '是否为免密钥供应商（如 Ollama 本地服务）：TRUE 时允许 api_key_encrypted 为空，执行时由 Java 引擎以占位符下发';

-- 2) Ollama 本地服务种子行（keyless 演示 + 开箱可用；模型需用户本地 pull 后按需修改）
--    ON CONFLICT 只补齐元数据，不覆盖用户已做的任何配置
INSERT INTO llm_provider_config (provider, display_name, base_url, default_model, supported_models, keyless, enabled)
VALUES
    ('ollama', 'Ollama 本地推理服务', 'http://localhost:11434/v1', 'llama3.1',
     '["llama3.1", "qwen2.5:7b", "deepseek-r1:8b"]'::jsonb, TRUE, TRUE)
ON CONFLICT (provider) DO UPDATE
    SET display_name     = EXCLUDED.display_name,
        default_model    = EXCLUDED.default_model,
        supported_models = EXCLUDED.supported_models,
        keyless          = EXCLUDED.keyless;
