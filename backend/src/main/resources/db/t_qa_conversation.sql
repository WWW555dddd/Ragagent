-- 持久化问答会话
CREATE TABLE IF NOT EXISTS t_qa_conversation (
    id               VARCHAR(20)  NOT NULL PRIMARY KEY,
    conversation_key VARCHAR(128) NOT NULL,
    user_id          VARCHAR(64)  NOT NULL,
    username         VARCHAR(64),
    title            VARCHAR(128) NOT NULL,
    message_count    INTEGER      NOT NULL DEFAULT 0,
    summary          TEXT,
    summary_message_count INTEGER  NOT NULL DEFAULT 0,
    last_message_at  TIMESTAMP,
    create_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    CONSTRAINT uk_qa_conversation_user_key UNIQUE (user_id, conversation_key)
);

CREATE INDEX IF NOT EXISTS idx_qa_conversation_user_time
    ON t_qa_conversation (user_id, last_message_at DESC);

ALTER TABLE t_qa_conversation
    ADD COLUMN IF NOT EXISTS summary TEXT;
ALTER TABLE t_qa_conversation
    ADD COLUMN IF NOT EXISTS summary_message_count INTEGER NOT NULL DEFAULT 0;

-- 持久化问答消息
CREATE TABLE IF NOT EXISTS t_qa_message (
    id               VARCHAR(20) NOT NULL PRIMARY KEY,
    conversation_id  VARCHAR(20) NOT NULL,
    role             VARCHAR(16) NOT NULL,
    content          TEXT        NOT NULL,
    references_json  TEXT,
    trace_json       TEXT,
    create_time      TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          SMALLINT    NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_qa_message_conversation_time
    ON t_qa_message (conversation_id, create_time);

COMMENT ON TABLE t_qa_conversation IS '问答会话';
COMMENT ON TABLE t_qa_message IS '问答会话消息';
