-- RAG 知识库文档分块表（t_knowledge_chunk）
-- embedding_text: 向量文本（章节路径 + 正文），重建向量的唯一正确来源，切勿用 content 重算
-- content_hash: sha256 幂等/去重；char_count/token_count: 统计
-- deleted: 逻辑删除标记（配合 MyBatis-Plus @TableLogic）
CREATE TABLE IF NOT EXISTS t_knowledge_chunk (
    id             VARCHAR(20)  NOT NULL PRIMARY KEY,
    kb_id          VARCHAR(20)  NOT NULL,
    doc_id         VARCHAR(20)  NOT NULL,
    chunk_index    INTEGER      NOT NULL DEFAULT 0,
    content        TEXT         NOT NULL,
    content_hash   VARCHAR(64),
    char_count     INTEGER      DEFAULT 0,
    token_count    INTEGER      DEFAULT 0,
    embedding_text TEXT,
    enabled        SMALLINT     NOT NULL DEFAULT 1,
    created_by     VARCHAR(20)  NOT NULL,
    updated_by     VARCHAR(20),
    create_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted        SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_kc_doc_id ON t_knowledge_chunk (doc_id);
CREATE INDEX IF NOT EXISTS idx_kc_kb_id  ON t_knowledge_chunk (kb_id);
COMMENT ON TABLE t_knowledge_chunk IS 'RAG 知识库文档分块表';
