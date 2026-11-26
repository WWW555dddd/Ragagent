-- 知识库文档分块日志表（t_knowledge_document_chunk_log）
-- 记录每次分块执行（chunk / pipeline 两模式）的状态与分阶段耗时，供页面2「分块日志」展示
-- 该表无逻辑删除（与 ragent 一致）
CREATE TABLE IF NOT EXISTS t_knowledge_document_chunk_log (
    id               VARCHAR(20)  NOT NULL PRIMARY KEY,
    doc_id           VARCHAR(20)  NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    process_mode     VARCHAR(16),
    parse_profile    VARCHAR(16),
    pipeline_id      VARCHAR(20),
    extract_duration BIGINT,
    chunk_duration   BIGINT,
    embed_duration   BIGINT,
    persist_duration BIGINT,
    total_duration   BIGINT,
    chunk_count      INTEGER,
    error_message    TEXT,
    start_time       TIMESTAMP,
    end_time         TIMESTAMP,
    create_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_doc_id_log ON t_knowledge_document_chunk_log (doc_id);
COMMENT ON TABLE t_knowledge_document_chunk_log IS '知识库文档分块日志表';
