-- 通用演示意图树
-- 使用前提：系统中已经创建至少一个知识库。
-- 脚本会自动选择最早创建的有效知识库作为所有 KB 意图的检索目标。
-- 如果想绑定其他知识库，请修改下方 ORDER BY / WHERE 条件。
-- 本脚本可重复执行，会按 id 更新已有节点。

BEGIN;

DO $seed$
DECLARE
    v_kb_id VARCHAR(20);
    v_collection_name VARCHAR(64);
    v_collection_names JSONB;
BEGIN
    SELECT id, collection_name
      INTO v_kb_id, v_collection_name
      FROM t_knowledge_base
     WHERE deleted = 0
     ORDER BY create_time ASC, id ASC
     LIMIT 1;

    IF v_kb_id IS NULL OR v_collection_name IS NULL THEN
        RAISE EXCEPTION '没有可用知识库：请先在页面创建知识库，再执行本脚本';
    END IF;

    v_collection_names := jsonb_build_array(v_collection_name);

    INSERT INTO t_intent_node (
        id, kb_id, intent_code, name, level, parent_code,
        description, examples, collection_name, collection_names, top_k,
        mcp_tool_id, kind, prompt_snippet, prompt_template,
        param_prompt_template, sort_order, enabled, create_by, update_by, deleted
    ) VALUES
    (
        '9920000000000000001', NULL, 'demo-knowledge',
        '企业知识助手', 0, NULL,
        '统一管理知识库问答、文档检索和助手基础能力',
        jsonb_build_array(
            '当前知识库里有哪些内容？',
            '你能帮我查询哪些资料？',
            '介绍一下这个助手'
        )::text,
        NULL, '[]'::jsonb, NULL,
        NULL, 0, NULL, NULL,
        NULL, 10, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000002', NULL, 'demo-kb',
        '知识库问答', 1, 'demo-knowledge',
        '基于当前知识库进行内容检索、总结和事实问答',
        jsonb_build_array(
            '根据知识库回答我的问题',
            '总结当前知识库的主要内容',
            '文档里提到了哪些重点内容？'
        )::text,
        NULL, '[]'::jsonb, NULL,
        NULL, 0, NULL, NULL,
        NULL, 110, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000003', NULL, 'demo-assistant',
        '助手能力', 1, 'demo-knowledge',
        '助手身份介绍、能力说明、问候和简单对话',
        jsonb_build_array(
            '你是谁？',
            '你能做什么？',
            '你好'
        )::text,
        NULL, '[]'::jsonb, NULL,
        NULL, 1, NULL, NULL,
        NULL, 210, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000011', v_kb_id, 'demo-kb-content',
        '文档内容问答', 2, 'demo-kb',
        '针对知识库文档中的具体内容、定义、流程和事实进行回答',
        jsonb_build_array(
            '根据文档回答我的问题',
            '这项功能具体是怎么实现的？',
            '文档里对这个概念是怎么定义的？'
        )::text,
        v_collection_name, v_collection_names, 5,
        NULL, 0,
        '只依据检索到的文档片段回答；资料不足时明确说明无法确定，不要编造。',
        NULL, NULL, 120, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000012', v_kb_id, 'demo-kb-summary',
        '文档总结', 2, 'demo-kb',
        '对知识库或指定文档进行概要、要点和结论提炼',
        jsonb_build_array(
            '总结当前知识库的主要内容',
            '帮我提炼文档中的重点',
            '用几句话概括这些资料'
        )::text,
        v_collection_name, v_collection_names, 5,
        NULL, 0,
        '优先按主题归纳文档内容；只使用检索片段中已有的事实，不添加未出现的结论。',
        NULL, NULL, 130, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000013', v_kb_id, 'demo-kb-fact',
        '事实查询', 2, 'demo-kb',
        '查询文档中明确出现的名称、时间、金额、人员和步骤等信息',
        jsonb_build_array(
            '文档中提到了哪些关键数据？',
            '这个项目由谁负责？',
            '资料里写明的时间是什么？'
        )::text,
        v_collection_name, v_collection_names, 5,
        NULL, 0,
        '事实类问题必须严格依据原文；原文没有明确提供的信息应说明未找到，不能推测。',
        NULL, NULL, 140, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000021', NULL, 'demo-assistant-identity',
        '助手身份介绍', 2, 'demo-assistant',
        '介绍助手是谁、具备哪些能力以及如何使用知识库问答',
        jsonb_build_array(
            '你是谁？',
            '你能帮我做什么？',
            '这个助手支持哪些功能？'
        )::text,
        NULL, '[]'::jsonb, NULL,
        NULL, 1, NULL,
        '你是 TestRAG 提供的知识库问答助手。请简洁说明你可以检索知识库、总结文档并依据资料回答问题；资料不足时应明确说明，不要编造能力或事实。',
        NULL, 220, 1, 'seed', 'seed', 0
    ),
    (
        '9920000000000000022', NULL, 'demo-smalltalk',
        '问候与闲聊', 2, 'demo-assistant',
        '处理你好、早上好、在吗、谢谢等简单社交对话',
        jsonb_build_array(
            '你好',
            '早上好',
            '在吗？',
            '谢谢你'
        )::text,
        NULL, '[]'::jsonb, NULL,
        NULL, 1, NULL,
        '请用简洁、友好的中文回应问候和感谢，并自然引导用户提出具体的知识库问题。',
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

    RAISE NOTICE '演示意图树已写入，绑定知识库 kb_id=%, collection=%',
        v_kb_id, v_collection_name;
END;
$seed$;

COMMIT;

-- 写入后可在页面刷新意图树。
-- Redis 中的旧意图树缓存可能会在最长缓存周期内继续存在，重新登录或等待缓存刷新即可。
