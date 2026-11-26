-- 智能体档案表
-- builtin: 1 内置（不可编辑删除） 0 用户创建
-- active:  1 当前激活（全局唯一） 0 未激活
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_agent_profile (
    id          VARCHAR(20)  NOT NULL PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    description VARCHAR(512),
    avatar      VARCHAR(32),
    builtin     SMALLINT     NOT NULL DEFAULT 0,
    active      SMALLINT     NOT NULL DEFAULT 0,
    create_by   VARCHAR(20),
    update_by   VARCHAR(20),
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

-- 内置智能体种子数据：builtin=1, active=1，回落链的基线
-- 后续 AgentPromptResolver 运行时会以此为 fallback
INSERT INTO t_agent_profile
    (id, name, description, avatar, builtin, active, create_by, update_by, create_time, update_time)
VALUES
    ('1935000000000000999', '默认助手', '系统内置智能体，所有空槽位的回落终点', NULL, 1, 1, 'system', 'system', '2026-10-13 10:00:00', '2026-10-13 10:00:00')
ON CONFLICT (id) DO NOTHING;
