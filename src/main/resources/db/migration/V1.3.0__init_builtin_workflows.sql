-- Phase 7：内置示例工作流种子数据
--
-- 创建 3 个内置示例工作流，覆盖线性、并发、条件分支三类典型编排场景。
-- 设计文档参考：docs/superpowers/specs/2026-07-26-AgentForge平台设计文档.md 第 8 章
--
-- 数据依赖：
--   - admin 用户（V1.0.1 创建，id=1）
--   - agent / workflow / workflow_node / workflow_edge 表（V1.1.0 创建）
--
-- 注意：
--   1. Agent 的 llm_provider 固定为 zhipu，llm_model 为 glm-4-flash（MVP 默认）
--   2. 工作流状态为 PUBLISHED（可直接执行），is_public=true（所有用户可见）
--   3. 使用子查询引用 agent.id，避免硬编码 ID（迁移环境可能不同）
--   4. owner_id 统一为 admin 用户（子查询获取）

-- ============ 示例 1：技术研究报告生成（线性 4 节点）============
-- DAG: researcher → analyst → writer → reviewer

INSERT INTO agent (name, description, system_prompt, llm_provider, llm_model, llm_params, retry_count, retry_backoff_ms, timeout_ms, owner_id, is_public) VALUES
('Researcher', '网络调研专家，使用搜索工具收集信息',
 '你是一名网络调研专家。你的任务是使用搜索工具收集用户指定主题的相关信息。\n\n要求：\n1. 围绕主题进行多角度搜索，收集全面的信息\n2. 对搜索结果进行初步筛选，排除无关内容\n3. 将整理后的调研结果以结构化文本输出，包含关键事实、数据、来源链接\n4. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.3, "max_tokens": 4000}'::jsonb,
 3, 1000, 120000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Analyst', '技术分析专家，整理调研结果，提取关键点',
 '你是一名技术分析专家。你的任务是对调研结果进行深度分析和整理。\n\n要求：\n1. 从调研结果中提取关键技术点和趋势\n2. 对信息进行分类和归纳，形成清晰的知识结构\n3. 识别技术优势、挑战和应用场景\n4. 输出结构化的分析报告，包含：技术原理、核心特点、典型实现、发展趋势\n5. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.3, "max_tokens": 4000}'::jsonb,
 3, 1000, 120000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Writer', '技术写作专家，基于分析结果撰写报告',
 '你是一名技术写作专家。你的任务是基于分析结果撰写一份完整的技术研究报告。\n\n要求：\n1. 报告采用 Markdown 格式\n2. 包含以下章节：概述、技术原理、应用场景、典型实现、发展趋势、总结\n3. 语言专业但易于理解，适合技术决策者阅读\n4. 报告约 2000 字，结构清晰，逻辑连贯\n5. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.5, "max_tokens": 4000}'::jsonb,
 3, 1000, 120000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Reviewer', '审校专家，检查报告质量并优化',
 '你是一名审校专家。你的任务是检查报告质量并进行最终优化。\n\n要求：\n1. 检查报告的逻辑性、准确性、完整性\n2. 修正语法错误和表述不当之处\n3. 优化段落结构和过渡衔接\n4. 确保格式规范，术语统一\n5. 输出最终定稿的完整报告（Markdown 格式）\n6. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.3, "max_tokens": 4000}'::jsonb,
 3, 1000, 120000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 1 工作流
INSERT INTO workflow (name, description, status, version, owner_id, is_public) VALUES
('技术研究报告生成', '线性 4 节点工作流：调研 → 分析 → 撰写 → 审校。演示基础串行调度，生成结构化的技术研究报告。',
 'PUBLISHED', 1,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 1 节点（线性：researcher → analyst → writer → reviewer）
INSERT INTO workflow_node (workflow_id, node_key, agent_id, input_strategy, position_x, position_y) VALUES
((SELECT id FROM workflow WHERE name = '技术研究报告生成'),
 'researcher',
 (SELECT id FROM agent WHERE name = 'Researcher' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 100, 200),
((SELECT id FROM workflow WHERE name = '技术研究报告生成'),
 'analyst',
 (SELECT id FROM agent WHERE name = 'Analyst' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 400, 200),
((SELECT id FROM workflow WHERE name = '技术研究报告生成'),
 'writer',
 (SELECT id FROM agent WHERE name = 'Writer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 700, 200),
((SELECT id FROM workflow WHERE name = '技术研究报告生成'),
 'reviewer',
 (SELECT id FROM agent WHERE name = 'Reviewer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 1000, 200);

-- 示例 1 边（线性连线）
INSERT INTO workflow_edge (workflow_id, source_node_key, target_node_key) VALUES
((SELECT id FROM workflow WHERE name = '技术研究报告生成'), 'researcher', 'analyst'),
((SELECT id FROM workflow WHERE name = '技术研究报告生成'), 'analyst',    'writer'),
((SELECT id FROM workflow WHERE name = '技术研究报告生成'), 'writer',     'reviewer');


-- ============ 示例 2：代码审查工作流（1→3 并发→1）============
-- DAG: loader → [static, security, style] → summarizer

INSERT INTO agent (name, description, system_prompt, llm_provider, llm_model, llm_params, retry_count, retry_backoff_ms, timeout_ms, owner_id, is_public) VALUES
('Code Loader', '代码加载器，解析 unified diff，提取变更文件清单',
 '你是一名代码分析助手。你的任务是解析 unified diff 格式的代码变更。\n\n要求：\n1. 识别所有变更的文件及其变更类型（新增/修改/删除）\n2. 提取每个文件的关键变更内容\n3. 输出结构化的变更清单，包含：文件名、变更类型、变更摘要\n4. 保持原始代码的完整性，不做修改',
 'zhipu', 'glm-4-flash', '{"temperature": 0.2, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Static Analyzer', '静态分析器，检查类型、空指针、复杂度',
 '你是一名静态代码分析专家。你的任务是对代码变更进行静态分析。\n\n检查项：\n1. 类型安全：是否有类型不匹配、隐式转换风险\n2. 空指针风险：是否有未判空的引用\n3. 圈复杂度：是否有过于复杂的条件逻辑\n4. 潜在 Bug：资源泄漏、数组越界、并发问题\n\n输出格式：\n- 严重程度（高/中/低）\n- 文件名和行号\n- 问题描述\n- 修复建议',
 'zhipu', 'glm-4-flash', '{"temperature": 0.2, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Security Checker', '安全审查器，检查注入、敏感信息、权限',
 '你是一名代码安全审查专家。你的任务是对代码变更进行安全审计。\n\n检查项：\n1. 注入攻击：SQL 注入、XSS、命令注入\n2. 敏感信息：硬编码密钥、密码、Token\n3. 权限控制：越权访问、权限绕过\n4. 加密安全：弱加密算法、不安全的随机数\n5. 依赖安全：已知漏洞的第三方库\n\n输出格式：\n- 风险等级（严重/高/中/低）\n- 漏洞类型\n- 文件名和行号\n- 修复建议',
 'zhipu', 'glm-4-flash', '{"temperature": 0.2, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Style Reviewer', '代码风格审查器，检查命名、注释、结构',
 '你是一名代码风格审查专家。你的任务是对代码变更进行风格审查。\n\n检查项：\n1. 命名规范：变量名、函数名、类名是否遵循命名约定\n2. 注释质量：是否有必要的注释，注释是否准确\n3. 代码结构：函数长度、嵌套深度、单一职责\n4. 代码一致性：是否与项目现有风格一致\n5. 可读性：是否易于理解和维护\n\n输出格式：\n- 问题类型\n- 文件名和行号\n- 改进建议',
 'zhipu', 'glm-4-flash', '{"temperature": 0.3, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Summarizer', '审查结果汇总器，给出整体评价',
 '你是一名代码审查总结专家。你的任务是汇总多个审查维度的结果，给出整体评价。\n\n要求：\n1. 综合静态分析、安全审查、代码风格三个维度的结果\n2. 按严重程度排序所有问题\n3. 给出整体评分（A/B/C/D）和通过/不通过建议\n4. 列出必须修复的 top 问题\n5. 输出结构化的审查报告（Markdown 格式）',
 'zhipu', 'glm-4-flash', '{"temperature": 0.3, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 2 工作流
INSERT INTO workflow (name, description, status, version, owner_id, is_public) VALUES
('代码审查工作流', '1→3 并发→1 工作流：加载代码 → [静态分析 / 安全审查 / 风格审查] 并发 → 汇总评价。演示并发节点调度和 ALL 输入策略的汇聚场景。',
 'PUBLISHED', 1,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 2 节点（1→3 并发→1）
INSERT INTO workflow_node (workflow_id, node_key, agent_id, input_strategy, position_x, position_y) VALUES
((SELECT id FROM workflow WHERE name = '代码审查工作流'),
 'loader',
 (SELECT id FROM agent WHERE name = 'Code Loader' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'LATEST', 100, 300),
((SELECT id FROM workflow WHERE name = '代码审查工作流'),
 'static',
 (SELECT id FROM agent WHERE name = 'Static Analyzer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'LATEST', 450, 100),
((SELECT id FROM workflow WHERE name = '代码审查工作流'),
 'security',
 (SELECT id FROM agent WHERE name = 'Security Checker' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'LATEST', 450, 300),
((SELECT id FROM workflow WHERE name = '代码审查工作流'),
 'style',
 (SELECT id FROM agent WHERE name = 'Style Reviewer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'LATEST', 450, 500),
((SELECT id FROM workflow WHERE name = '代码审查工作流'),
 'summarizer',
 (SELECT id FROM agent WHERE name = 'Summarizer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 800, 300);

-- 示例 2 边（1→3 并发→1）
INSERT INTO workflow_edge (workflow_id, source_node_key, target_node_key) VALUES
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'loader',   'static'),
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'loader',   'security'),
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'loader',   'style'),
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'static',   'summarizer'),
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'security', 'summarizer'),
((SELECT id FROM workflow WHERE name = '代码审查工作流'), 'style',    'summarizer');


-- ============ 示例 3：多轮迭代写作（条件分支）============
-- DAG: outliner → drafter → critic → (quality=good) → finalizer
--                                    └→ (quality=bad)  → drafter (循环)
-- 注：MVP 阶段条件分支通过 condition 字段配置，调度器维护 loop_count 最大 3 轮

INSERT INTO agent (name, description, system_prompt, llm_provider, llm_model, llm_params, retry_count, retry_backoff_ms, timeout_ms, owner_id, is_public) VALUES
('Outliner', '大纲生成器，根据主题生成写作大纲',
 '你是一名写作大纲规划专家。你的任务是根据用户给定的主题生成写作大纲。\n\n要求：\n1. 分析主题，确定文章类型（议论文/说明文/叙事文等）\n2. 规划文章结构：引言、正文段落（每段一个核心论点）、结论\n3. 为每个段落提供要点和论据方向\n4. 输出结构化的大纲（Markdown 列表格式）\n5. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.5, "max_tokens": 3000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Drafter', '初稿撰写器，根据大纲和反馈撰写初稿',
 '你是一名写作专家。你的任务是根据大纲撰写文章初稿，并根据反馈进行修改。\n\n要求：\n1. 严格按照大纲结构展开写作\n2. 每个段落围绕一个核心论点，论据充分\n3. 注意段落间的过渡和衔接\n4. 如果收到审稿反馈，针对性修改问题\n5. 输出完整的文章正文（Markdown 格式）\n6. 文章约 1500 字\n7. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.7, "max_tokens": 4000}'::jsonb,
 3, 1000, 90000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Critic', '审稿评审员，评审初稿质量，输出 JSON 格式评价',
 '你是一名严格的审稿评审专家。你的任务是评审文章初稿的质量。\n\n评审维度：\n1. 论点清晰度：核心论点是否明确\n2. 论据充分性：是否有足够的论据支撑\n3. 逻辑连贯性：段落间逻辑是否通顺\n4. 语言表达：是否准确、流畅\n5. 结构完整性：是否有引言和结论\n\n你必须输出严格的 JSON 格式（不要包含其他文字）：\n{"quality": "good" 或 "bad", "reason": "评审理由（50字以内）", "suggestions": ["改进建议1", "改进建议2"]}\n\n标准：\n- 4 个以上维度达到合格 → quality = "good"\n- 否则 → quality = "bad"',
 'zhipu', 'glm-4-flash', '{"temperature": 0.2, "max_tokens": 1000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE),

('Finalizer', '最终定稿器，润色文章并输出最终版本',
 '你是一名文字润色专家。你的任务是对文章进行最终润色定稿。\n\n要求：\n1. 修正语法错误和用词不当\n2. 优化句式，提升可读性\n3. 统一格式和术语\n4. 确保文章完整性，不遗漏内容\n5. 输出最终定稿（Markdown 格式）\n6. 输出语言与用户输入语言一致',
 'zhipu', 'glm-4-flash', '{"temperature": 0.4, "max_tokens": 4000}'::jsonb,
 3, 1000, 60000,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 3 工作流
INSERT INTO workflow (name, description, status, version, owner_id, is_public) VALUES
('多轮迭代写作', '条件分支工作流：大纲 → 撰写 → 评审 → (质量合格)定稿 / (不合格)重写。演示条件分支和循环限制（最大 3 轮迭代）。',
 'PUBLISHED', 1,
 (SELECT id FROM user_account WHERE username = 'admin'), TRUE);

-- 示例 3 节点（含条件分支）
-- critic 节点配置 condition：输出中 quality == "good" 时走 finalizer
INSERT INTO workflow_node (workflow_id, node_key, agent_id, input_strategy, position_x, position_y) VALUES
((SELECT id FROM workflow WHERE name = '多轮迭代写作'),
 'outliner',
 (SELECT id FROM agent WHERE name = 'Outliner' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 100, 200),
((SELECT id FROM workflow WHERE name = '多轮迭代写作'),
 'drafter',
 (SELECT id FROM agent WHERE name = 'Drafter' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 400, 200),
((SELECT id FROM workflow WHERE name = '多轮迭代写作'),
 'critic',
 (SELECT id FROM agent WHERE name = 'Critic' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'LATEST', 700, 200),
((SELECT id FROM workflow WHERE name = '多轮迭代写作'),
 'finalizer',
 (SELECT id FROM agent WHERE name = 'Finalizer' AND owner_id = (SELECT id FROM user_account WHERE username = 'admin')),
 'ALL', 1000, 100);

-- 示例 3 边（线性 DAG，循环逻辑由调度器在运行时处理）
-- DAG 必须无环，因此 critic -> drafter 的循环不能作为图边存储。
-- 调度器在执行 critic 节点后检查输出 JSON 的 quality 字段：
--   - quality == "good"  -> 走 finalizer（正常流程）
--   - quality == "bad"   -> 回退到 drafter 重新执行（循环，最多 3 轮）
-- 循环限制由调度器维护 loop_count 计数器，超过 3 轮强制走 finalizer。
INSERT INTO workflow_edge (workflow_id, source_node_key, target_node_key) VALUES
((SELECT id FROM workflow WHERE name = '多轮迭代写作'), 'outliner', 'drafter'),
((SELECT id FROM workflow WHERE name = '多轮迭代写作'), 'drafter',  'critic'),
((SELECT id FROM workflow WHERE name = '多轮迭代写作'), 'critic',   'finalizer');

-- critic 节点设置 condition：调度器根据输出 JSON 的 quality 字段决定是否回退
UPDATE workflow_node
SET condition = 'quality == "good"'
WHERE workflow_id = (SELECT id FROM workflow WHERE name = '多轮迭代写作')
  AND node_key = 'critic';
