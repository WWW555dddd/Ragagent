package org.example.testrag.core.chunk.model;

/**
 * 已向量化的块：索引层的唯一入参（6.3 向量化落地后才有调用方，本阶段按 1:1 一并交付）
 * <p>
 * 与 {@link Chunk} 分开是为了让未向量化的块在类型上就进不了索引层；record 的 equals / hashCode 对数组按引用比较，
 * 此类型仅作数据传输，不应放进 Set 或作为 Map 键
 *
 * @param embedding 向量，维度由部署级配置固定，写入前已在向量化阶段校验
 */
public record EmbeddedChunk(Chunk chunk, float[] embedding) {

    public EmbeddedChunk {
        if (chunk == null) {
            throw new IllegalArgumentException("chunk 不能为 null");
        }
        if (embedding == null || embedding.length == 0) {
            throw new IllegalArgumentException("embedding 不能为空，chunkId=" + chunk.chunkId());
        }
    }

    public String chunkId() {
        return chunk.chunkId();
    }

    public int index() {
        return chunk.index();
    }

    public String content() {
        return chunk.content();
    }

    public String embeddingText() {
        return chunk.embeddingText();
    }

    public ChunkMetadata metadata() {
        return chunk.metadata();
    }

    public int dimension() {
        return embedding.length;
    }
}
