-- 复杂意图树模拟数据（可重复执行）
-- 在现有 mock 数据之外新增 3 个领域、8 个分类、20 个主题，共 31 个节点。
-- KB 节点继续绑定本地知识库 first / collection=main。
-- MCP 节点仅用于界面与层级测试，未配置真实工具时不要预期可执行。

BEGIN;

INSERT INTO t_intent_node (
    id, kb_id, intent_code, name, level, parent_code, description, examples,
    collection_name, collection_names, top_k, mcp_tool_id, kind,
    prompt_snippet, prompt_template, param_prompt_template, sort_order,
    enabled, create_by, update_by, deleted
) VALUES
    -- =========================================================
    -- 领域 1：科技保险服务
    -- =========================================================
    (
        '9910000000000000001', NULL, 'complex-domain-insurance',
        '科技保险服务', 0, NULL,
        '科技保险产品、专家协作与客户服务相关的业务知识域',
        '["科技保险服务包含哪些内容？","科技保险业务如何提供专业支持？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 300, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000002', NULL, 'complex-cat-product',
        '产品与保障', 1, 'complex-domain-insurance',
        '科技保险产品、知识产权保障和研发过程风险保障',
        '["科技企业适合哪些保险产品？","研发项目可以配置什么保障？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 310, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000003', NULL, 'complex-cat-expert',
        '专家协作', 1, 'complex-domain-insurance',
        '专家准入、智能匹配、服务派单和评价管理',
        '["专家如何参与科技保险服务？","专家服务怎样评价？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 320, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000004', NULL, 'complex-cat-customer',
        '客户服务', 1, 'complex-domain-insurance',
        '客户咨询引导、服务网点与人工服务转接',
        '["怎么联系人工客服？","在哪里可以咨询科技保险？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL, NULL, NULL, 330, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000101', '2125200055074447362', 'complex-topic-tech-insurance',
        '科技保险产品咨询', 2, 'complex-cat-product',
        '科技保险产品定位、适用对象和保障范围',
        '["科技保险主要保障什么风险？","高新技术企业能购买哪些科技保险？","科技保险和传统企业险有什么区别？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '优先从产品定位、适用企业、风险类型三个角度回答，不得虚构具体费率或未在资料中出现的条款。',
        NULL, NULL, 311, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000102', '2125200055074447362', 'complex-topic-ip-insurance',
        '知识产权保险咨询', 2, 'complex-cat-product',
        '专利、商标等知识产权风险保障与专业评估',
        '["知识产权保险保障哪些内容？","专利被侵权可以理赔吗？","知识产权价值如何评估？"]',
        'main', '["main"]'::jsonb, 4, NULL, 0,
        '涉及知识产权类型、风险事件和评估依据时严格引用资料；资料未明确的赔付条件必须标注无法确定。',
        NULL, NULL, 312, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000103', '2125200055074447362', 'complex-topic-rd-interruption',
        '研发中断保障咨询', 2, 'complex-cat-product',
        '研发、中试和成果转化中止造成的损失保障',
        '["研发中断保险是什么？","中试失败可以获得保障吗？","研发中断如何认定损失？"]',
        'main', '["main"]'::jsonb, 6, NULL, 0,
        '回答研发中断保障时，先说明适用阶段，再说明损失认定；资料不足时不要补充行业惯例。',
        NULL, NULL, 313, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000111', '2125200055074447362', 'complex-topic-expert-admission',
        '专家准入标准', 2, 'complex-cat-expert',
        '专家资质、产业经验和准入审核标准',
        '["专家入库需要什么条件？","高校专家如何进入专家库？","产业专家需要哪些证明材料？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答准入标准时按资质、经验、材料、审核流程组织内容，不得把建议标准表述为已发布制度。',
        NULL, NULL, 321, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000112', '2125200055074447362', 'complex-topic-expert-dispatch',
        '专家派单机制', 2, 'complex-cat-expert',
        '按专业、地域、时间、费用和任务紧急程度匹配专家',
        '["专家任务如何派单？","系统如何选择最合适的专家？","派单会考虑服务费用吗？"]',
        'main', '["main"]'::jsonb, 8, NULL, 0,
        '说明派单约束时需覆盖专业适配、地域、时效和费用；未实现的功能应明确为规划能力。',
        NULL, NULL, 322, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000113', '2125200055074447362', 'complex-topic-expert-evaluation',
        '专家评价机制', 2, 'complex-cat-expert',
        '专家服务绩效、信用评价与动态更新',
        '["专家服务如何评分？","专家信用等级怎么更新？","服务评价会参考哪些指标？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '区分评分指标、信用更新和结果应用，不得编造具体权重。',
        NULL, NULL, 323, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000121', NULL, 'complex-topic-service-outlet',
        '服务网点查询', 2, 'complex-cat-customer',
        '按城市查询科技保险服务网点和联系方式',
        '["南昌有哪些服务网点？","离我最近的营业厅在哪里？","查询江西人保服务地址"]',
        NULL, '[]'::jsonb, NULL, 'service_outlet_query', 2,
        '从问题中提取城市、区域或机构名称；用户未提供地点时应先追问，不得猜测位置。',
        '将网点查询结果整理为名称、地址、联系电话和服务时间。',
        '提取参数：city、district、keyword。缺少城市或关键词时标记为 null。',
        331, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000122', NULL, 'complex-topic-human-service',
        '人工客服转接', 2, 'complex-cat-customer',
        '用户要求人工客服、投诉或复杂业务协助',
        '["我要找人工客服","转人工","我要投诉","这个问题需要客服联系我"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '识别用户的人工服务诉求，简要确认问题类型，并引导用户通过人工客服渠道继续处理。',
        NULL, 332, 1, 'seed', 'seed', 0
    ),

    -- =========================================================
    -- 领域 2：项目运营
    -- =========================================================
    (
        '9910000000000000201', NULL, 'complex-domain-project',
        '项目运营', 0, NULL,
        '项目预算、验收、里程碑与知识库运营管理',
        '["项目运营包括哪些工作？","如何跟踪项目实施进度？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 400, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000202', NULL, 'complex-cat-project-control',
        '项目管理', 1, 'complex-domain-project',
        '预算执行、验收材料、里程碑和任务进度',
        '["项目如何验收？","如何查看项目里程碑？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 410, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000203', NULL, 'complex-cat-kb-operation',
        '知识库运营', 1, 'complex-domain-project',
        '知识库使用帮助、文档质量反馈和历史归档',
        '["知识库怎么维护？","如何反馈文档问题？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 420, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000211', '2125200055074447362', 'complex-topic-budget-execution',
        '预算执行说明', 2, 'complex-cat-project-control',
        '项目总预算、分项预算和费用执行规则',
        '["项目预算如何执行？","哪些费用属于劳务费？","项目预算调整需要什么流程？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '回答预算执行时区分预算总额、费用科目和支付规则；资料没有给出调整流程时明确说明。',
        NULL, NULL, 411, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000212', NULL, 'complex-topic-project-acceptance',
        '项目验收材料', 2, 'complex-cat-project-control',
        '验收报告、测试材料、成果证明和结题文档',
        '["项目验收需要准备哪些材料？","结题报告包含什么？","验收流程怎么走？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '按材料清单、审核要点、提交顺序回答项目验收问题，并提示以正式项目管理制度为准。',
        NULL, 412, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000213', NULL, 'complex-topic-milestone',
        '里程碑跟踪', 2, 'complex-cat-project-control',
        '查询项目关键节点、计划时间与完成状态',
        '["查看项目里程碑","当前项目进行到哪一步？","哪些任务已经延期？"]',
        NULL, '[]'::jsonb, NULL, 'project_milestone_query', 2,
        '提取项目名称或编号；无法确定具体项目时应先向用户追问。',
        '将里程碑结果按时间顺序和完成状态展示。',
        '提取参数：projectName、projectId、timeRange。缺少项目标识时值设为 null。',
        413, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000221', NULL, 'complex-topic-doc-feedback',
        '文档质量反馈', 2, 'complex-cat-kb-operation',
        '反馈文档内容错误、过期、缺失或解析异常',
        '["文档内容有错误怎么反馈？","知识库里的文件解析乱了","这份资料已经过期"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '说明如何反馈文档名称、问题和期望修正内容，并建议附上相关片段。',
        NULL, 421, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000222', '2125200055074447362', 'complex-topic-kb-help',
        '知识库使用帮助', 2, 'complex-cat-kb-operation',
        '上传、分块、检索、问答和反馈等使用说明',
        '["知识库怎么上传文档？","为什么检索不到内容？","分块失败怎么处理？"]',
        'main', '["main"]'::jsonb, 3, NULL, 0,
        '针对知识库操作问题给出按步骤的排查建议，区分数据问题、配置问题和外部服务问题。',
        NULL, NULL, 422, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000223', '2125200055074447362', 'complex-topic-archive',
        '历史归档查询', 2, 'complex-cat-kb-operation',
        '已归档历史版本、过期制度和历史项目资料',
        '["查询历史版本","找一下过期制度","历史项目材料在哪里？"]',
        'main', '["main"]'::jsonb, 5, NULL, 0,
        '仅查询明确标记为归档或历史版本的资料；没有归档标签时不得自行认定资料已废弃。',
        NULL, NULL, 423, 0, 'seed', 'seed', 0
    ),

    -- =========================================================
    -- 领域 3：内部支持
    -- =========================================================
    (
        '9910000000000000301', NULL, 'complex-domain-internal',
        '内部支持', 0, NULL,
        '账号权限、系统维护与旧版意图归档',
        '["内部系统问题怎么处理？","如何申请系统权限？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 500, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000302', NULL, 'complex-cat-account',
        '账号与权限', 1, 'complex-domain-internal',
        '账号申请、密码问题和权限调整',
        '["账号怎么申请？","忘记密码怎么办？","如何申请管理员权限？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 510, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000303', NULL, 'complex-cat-maintenance',
        '系统维护', 1, 'complex-domain-internal',
        '服务状态、版本发布和运维公告',
        '["系统现在能用吗？","最近发布了什么版本？"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 520, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000304', NULL, 'complex-cat-retired',
        '历史意图', 1, 'complex-domain-internal',
        '已停用的旧版制度与历史 FAQ，用于测试停用状态和级联显示',
        '["旧版制度","历史常见问题"]',
        NULL, '[]'::jsonb, NULL, NULL, 0,
        NULL, NULL, NULL, 530, 0, 'seed', 'seed', 0
    ),
    (
        '9910000000000000311', NULL, 'complex-topic-account-apply',
        '账号申请', 2, 'complex-cat-account',
        '新员工账号、临时账号和系统访问申请',
        '["新员工如何申请账号？","临时账号怎么开？","账号申请需要谁审批？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '说明账号申请需要提供身份、系统和权限范围，并提示由审批人确认。',
        NULL, 511, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000312', NULL, 'complex-topic-permission-change',
        '权限调整', 2, 'complex-cat-account',
        '查询和申请角色、菜单及数据权限变更',
        '["我为什么没有菜单权限？","申请增加数据权限","查看当前账号权限"]',
        NULL, '[]'::jsonb, NULL, 'permission_change_query', 2,
        '提取账号、系统、角色和权限类型；没有账号标识时必须追问。',
        '将权限调整结果整理为申请状态、审批人和生效时间。',
        '提取参数：account、system、role、permissionType。',
        512, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000313', NULL, 'complex-topic-service-status',
        '服务状态查询', 2, 'complex-cat-maintenance',
        '查询知识库、模型、消息队列和存储等基础服务状态',
        '["系统当前是否正常？","知识库服务可用吗？","Redis 和 RocketMQ 状态怎么样？"]',
        NULL, '[]'::jsonb, NULL, 'service_status_query', 2,
        '提取服务名称或环境名称；未指定范围时查询全部核心服务状态。',
        '按服务名称、当前状态、检查时间和异常说明输出结果。',
        '提取参数：serviceName、environment。',
        521, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000314', NULL, 'complex-topic-release-note',
        '版本发布说明', 2, 'complex-cat-maintenance',
        '介绍系统功能更新、修复内容和升级注意事项',
        '["最新版本更新了什么？","这次发布修复了哪些问题？","升级后要注意什么？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '按新增功能、问题修复、兼容性影响和升级步骤总结版本发布内容。',
        NULL, 522, 1, 'seed', 'seed', 0
    ),
    (
        '9910000000000000315', '2125200055074447362', 'complex-topic-old-policy',
        '旧版制度查询', 2, 'complex-cat-retired',
        '已停止使用的旧版制度与历史政策',
        '["查询旧版报销制度","找历史版本管理办法"]',
        'main', '["main"]'::jsonb, 3, NULL, 0,
        '查询历史制度时必须明确标注版本已停用，不得将旧制度作为当前规则回答。',
        NULL, NULL, 531, 0, 'seed', 'seed', 0
    ),
    (
        '9910000000000000316', NULL, 'complex-topic-old-faq',
        '历史 FAQ 查询', 2, 'complex-cat-retired',
        '已下线的历史常见问题与兼容说明',
        '["查看历史常见问题","旧版系统怎么操作？"]',
        NULL, '[]'::jsonb, NULL, NULL, 1,
        NULL,
        '说明历史 FAQ 仅供参考，当前操作以最新系统为准。',
        NULL, 532, 0, 'seed', 'seed', 0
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
