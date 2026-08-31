-- =====================================================================
-- V1.8.0 LLM 供应商目录入库（移除代码内置目录）
-- ---------------------------------------------------------------------
-- 背景：
--   LlmProviderCatalog（Java 代码内置的供应商静态注册表）整体退役。
--   供应商的全部配置——包括展示元数据（display_name / default_model /
--   supported_models）——统一存入 llm_provider_config 表，实现
--   「供应商数据只有数据库一处」：新增/编辑/删除供应商 = 增删改数据库行，
--   无需改动任何代码。
--
-- 变更内容：
--   1) 新增三列：display_name（显示名）、default_model（默认模型）、
--      supported_models（模型列表，JSONB 字符串数组，与 agent_mcp.enabled_tools
--      同一 TypeHandler 处理方式）；
--   2) 放开 api_key_encrypted 的 NOT NULL 约束：种子行没有密钥（密钥必须由
--      用户在 LLM 供应商页配置，落库时才加密写入），hasApiKey 语义改为
--      「api_key_encrypted IS NOT NULL」；
--   3) 种子三条内置供应商记录（zhipu / deepseek / openai），只带元数据和
--      baseUrl，不带密钥。ON CONFLICT 仅补齐元数据，绝不覆盖用户已配置的
--      api_key_encrypted / base_url / enabled。
-- =====================================================================

-- 1) 新增展示元数据列
ALTER TABLE llm_provider_config
    ADD COLUMN display_name     VARCHAR(100),
    ADD COLUMN default_model    VARCHAR(100),
    ADD COLUMN supported_models JSONB        NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN llm_provider_config.display_name IS '供应商显示名称（前端展示用，如「智谱开放平台 (BigModel)」）';
COMMENT ON COLUMN llm_provider_config.default_model IS '默认模型（Agent 抽屉选中该供应商时预选；建 Agent 时仍需显式选择模型）';
COMMENT ON COLUMN llm_provider_config.supported_models IS '可选模型列表（JSONB 字符串数组，前端模型下拉用，如 ["glm-4-flash","glm-4-plus"]）';

-- 2) 放开密钥非空约束：种子行无密钥，用户配置后才写入
ALTER TABLE llm_provider_config
    ALTER COLUMN api_key_encrypted DROP NOT NULL;

COMMENT ON COLUMN llm_provider_config.api_key_encrypted IS 'AES-256-GCM 加密后的 API Key（BYTEA），未配置密钥时为 NULL';

-- 3) 种子三条内置供应商（密钥均为 NULL，等待用户在页面配置）
INSERT INTO llm_provider_config (provider, display_name, base_url, default_model, supported_models, enabled)
VALUES
    ('zhipu',    '智谱开放平台 (BigModel)', 'https://open.bigmodel.cn/api/paas/v4', 'glm-4-flash',
     '["glm-4-flash", "glm-4-plus", "glm-4-air"]'::jsonb, TRUE),
    ('deepseek', 'DeepSeek API 网关',       'https://api.deepseek.com/v1',           'deepseek-chat',
     '["deepseek-chat", "deepseek-reasoner", "deepseek-coder"]'::jsonb, TRUE),
    ('openai',   'OpenAI 官方 API',         'https://api.openai.com/v1',             'gpt-4o-mini',
     '["gpt-4o", "gpt-4o-mini", "o1-preview"]'::jsonb, TRUE)
ON CONFLICT (provider) DO UPDATE
    -- 仅补齐展示元数据；绝不触碰用户已配置的 api_key_encrypted / base_url / enabled
    SET display_name     = EXCLUDED.display_name,
        default_model    = EXCLUDED.default_model,
        supported_models = EXCLUDED.supported_models;
