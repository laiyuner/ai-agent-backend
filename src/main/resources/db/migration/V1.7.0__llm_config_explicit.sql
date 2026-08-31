-- =====================================================================
-- V1.7.0 LLM 配置显式化（路线 B）
-- ---------------------------------------------------------------------
-- 背景：
--   架构约定变更为「三项下发数据（api_key / base_url / model）全部只存数据库，
--   Java 执行引擎与 Python Runtime 均不做任何运行时默认值兜底，缺一即 fail-fast」。
--   历史数据中存在两类隐式空值，本迁移将其回填为显式值：
--     1) agent.llm_model 为空的脏数据（建 Agent 时 @NotBlank 已强制必填，
--        此处仅兜底历史/手工插入的数据）——按供应商回填目录默认模型；
--     2) llm_provider_config.base_url 为空（用户保存密钥时未自定义、
--        且早于"保存时种子落库"逻辑上线）——按供应商回填目录默认 Base URL。
--   回填后执行引擎读库即得完整三项，无需运行时解析默认值。
-- 与代码目录 LlmProviderCatalog 的默认值保持一致，勿单独修改一侧。
-- =====================================================================

-- 1) 存量 Agent：llm_model 为空时按供应商回填默认模型
UPDATE agent SET llm_model = 'glm-4-flash'
WHERE (llm_model IS NULL OR llm_model = '') AND llm_provider = 'zhipu';

UPDATE agent SET llm_model = 'deepseek-chat'
WHERE (llm_model IS NULL OR llm_model = '') AND llm_provider = 'deepseek';

UPDATE agent SET llm_model = 'gpt-4o-mini'
WHERE (llm_model IS NULL OR llm_model = '') AND llm_provider = 'openai';

-- 2) 存量供应商配置：base_url 为空时按供应商回填默认 Base URL
UPDATE llm_provider_config SET base_url = 'https://open.bigmodel.cn/api/paas/v4'
WHERE (base_url IS NULL OR base_url = '') AND provider = 'zhipu';

UPDATE llm_provider_config SET base_url = 'https://api.deepseek.com/v1'
WHERE (base_url IS NULL OR base_url = '') AND provider = 'deepseek';

UPDATE llm_provider_config SET base_url = 'https://api.openai.com/v1'
WHERE (base_url IS NULL OR base_url = '') AND provider = 'openai';
