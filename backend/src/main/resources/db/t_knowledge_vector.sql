-- ============================================
-- 向量存储表（阶段 6.3：pgvector）
-- 需先安装 pgvector 扩展；维度 1536 与 rag.default.dimension 及嵌入模型输出一致
-- HNSW 索引名 idx_kv_embedding_hnsw 与 PgVectorStoreAdmin.ensureVectorSpace 的检查名一致，
-- 故手动建表后应用启动/建库时 ensureVectorSpace 会幂等跳过，不会重复建索引
-- ============================================
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS t_knowledge_vector (
    id              VARCHAR(20) PRIMARY KEY,
    collection_name VARCHAR(64) NOT NULL,
    content         TEXT,
    metadata        JSONB,
    embedding       vector(1536)
);

CREATE INDEX IF NOT EXISTS idx_kv_collection_name ON t_knowledge_vector (collection_name);
CREATE INDEX IF NOT EXISTS idx_kv_metadata ON t_knowledge_vector USING gin(metadata);
CREATE INDEX IF NOT EXISTS idx_kv_embedding_hnsw ON t_knowledge_vector USING hnsw (embedding vector_cosine_ops);

COMMENT ON TABLE  t_knowledge_vector                 IS '知识库向量存储表';
COMMENT ON COLUMN t_knowledge_vector.id              IS '分块ID';
COMMENT ON COLUMN t_knowledge_vector.collection_name IS '知识库Collection';
COMMENT ON COLUMN t_knowledge_vector.content         IS '分块文本内容';
COMMENT ON COLUMN t_knowledge_vector.metadata        IS '元数据';
COMMENT ON COLUMN t_knowledge_vector.embedding       IS '向量';
