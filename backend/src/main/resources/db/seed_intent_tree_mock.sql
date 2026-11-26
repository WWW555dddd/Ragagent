-- 意图树模拟数据（可重复执行）
-- 依赖当前本地知识库：first / collection=main
-- DOMAIN/CATEGORY 仅用于组织问题；只有叶子 TOPIC 参与运行时识别。
-- 本批次包含 KB 与 SYSTEM，MCP 暂不配置。

BEGIN;

INSERT INTO t_intent_node (
    id, kb_id, intent_code, name, level, parent_code, description, examples,
    collection_name, collection_names, top_k, mcp_tool_id, kind,
    prompt_snippet, prompt_template, param_prompt_template, sort_order,
    enabled, create_by, update_by, deleted
) VALUES
    (
        '9900000000000000001', NULL, 'mock-enterprise',
        '企业知识', 0, NULL,
        '企业项目、制度、文档与助手能力的统一知识域',
        '["企业里有哪些知识可以查询？","介绍一下当前的企业知识范围"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 10, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000002', NULL, 'mock-project',
        '人保专家库项目', 1, 'mock-enterprise',
        '围绕科技保险专家管理与协同服务平台项目的背景、预算、分工和关键技术',
        '["人保专家库项目是做什么的？","介绍一下科技保险专家管理平台"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 20, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000003', NULL, 'mock-document',
        '通用文档问答', 1, 'mock-enterprise',
        '对已入库文档进行内容查询、总结和事实提取',
        '["总结一下当前知识库的文档","文档里有哪些关键内容？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 30, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000004', NULL, 'mock-assistant',
        '助手能力', 1, 'mock-enterprise',
        '涉及助手身份、能力介绍、问候和简单对话引导',
        '["你是谁？","你能做什么？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL, NULL, NULL, 40, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000011', '2125200055074447362', 'mock-project-overview',
        '项目概况咨询', 2, 'mock-project',
        '项目名称、立项背景、建设目标、承担单位和项目定位',
        '["人保专家库项目是做什么的？","这个项目的建设背景和目标是什么？","科技保险专家管理与协同服务平台有哪些承担单位？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答项目概况时，优先说明项目名称、建设背景、目标、承担单位和业务定位；资料没有明确的信息不能推测。',
        NULL, NULL, 110, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000012', '2125200055074447362', 'mock-project-budget',
        '项目预算咨询', 2, 'mock-project',
        '项目总经费、预算构成、出资单位和费用用途',
        '["项目总预算是多少？","45.13万元经费怎么分配？","项目经费由谁承担？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答预算时必须准确区分总经费与各分项金额。原文日期或其他字段为空时应明确说明未提供，不得把空占位符当成有效内容。',
        NULL, NULL, 120, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000013', '2125200055074447362', 'mock-project-team',
        '项目组织与分工咨询', 2, 'mock-project',
        '三家承担单位各自的职责、联合任务和协作机制',
        '["三家单位分别负责什么？","南昌大学承担哪些任务？","项目如何开展联合试点？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答组织分工时，分别说明中国人保财险江西省分公司、南昌大学和江西省科技成果转移转化中心的职责，再说明三方联合任务。',
        NULL, NULL, 130, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000014', '2125200055074447362', 'mock-project-tech',
        '项目关键技术咨询', 2, 'mock-project',
        '专家数据治理、能力画像、知识图谱、智能匹配、过程留痕和知识沉淀技术',
        '["项目有哪些关键技术？","专家智能匹配准备怎么做？","项目如何构建专家能力画像？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答关键技术时，按资料中的编号列出技术名称及具体用途，不要把尚未在资料中实现的能力表述为已经上线。',
        NULL, NULL, 140, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000015', '2125200055074447362', 'mock-document-qa',
        '知识库内容问答', 2, 'mock-document',
        '对当前知识库中的任意文档进行内容检索、总结和事实问答',
        '["总结当前知识库的主要内容","根据文档回答我的问题","文档中提到了哪些重点内容？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '只依据检索到的文档内容回答。资料不足时明确说明无法确定，并指出缺少的信息。',
        NULL, NULL, 210, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000021', NULL, 'mock-assistant-identity',
        '助手身份介绍', 2, 'mock-assistant',
        '助手是谁、能做什么、如何使用知识库问答',
        '["你是谁？","你能帮我做什么？","这个助手支持哪些功能？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '你是由 testrag 提供的企业知识库问答助手。请简洁说明你可以检索知识库、总结文档并在资料不足时明确说明，不要编造尚未提供的功能。',
        NULL, 220, 1, 'seed', 'seed', 0
    ),
    (
        '9900000000000000022', NULL, 'mock-smalltalk',
        '闲聊与问候', 2, 'mock-assistant',
        '你好、早上好、在吗、谢谢等简单社交对话',
        '["你好","早上好","在吗？","谢谢你"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '以简洁、友好的中文回应问候和感谢，并适当引导用户提出具体问题。',
        NULL, 230, 1, 'seed', 'seed', 0
    )
ON CONFLICT (id) DO UPDATE SET
    kb_id = EXCLUDED.kb_id,
    intent_code = EXCLUDED.intent_code,
    name = EXCLUDED.name,
    level = EXCLUDED.level,
    parent_code = EXCLUDED.parent_code,
    description = EXCLUDED.description,
    examples = EXCLUDED.examples,
    collection_name = EXCLUDED.collection_name,
    collection_names = EXCLUDED.collection_names,
    top_k = EXCLUDED.top_k,
    mcp_tool_id = EXCLUDED.mcp_tool_id,
    kind = EXCLUDED.kind,
    prompt_snippet = EXCLUDED.prompt_snippet,
    prompt_template = EXCLUDED.prompt_template,
    param_prompt_template = EXCLUDED.param_prompt_template,
    sort_order = EXCLUDED.sort_order,
    enabled = EXCLUDED.enabled,
    update_by = 'seed',
    update_time = CURRENT_TIMESTAMP,
    deleted = 0;

COMMIT;
