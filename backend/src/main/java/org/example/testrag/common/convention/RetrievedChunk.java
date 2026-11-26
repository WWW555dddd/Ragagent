package org.example.testrag.common.convention;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Comparator;

/**
 * RAG 检索命中的文档分块。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class RetrievedChunk {

    /**
     * 相关性降序。缺分与非有限值统一沉底，避免 NaN 因比较器语义抢占首位。
     */
    public static final Comparator<RetrievedChunk> BY_SCORE_DESC =
            (left, right) -> Float.compare(sortScore(right), sortScore(left));

    private static float sortScore(RetrievedChunk chunk) {
        Float score = chunk == null ? null : chunk.getScore();
        return score == null || !Float.isFinite(score) ? Float.NEGATIVE_INFINITY : score;
    }

    /**
     * 向量库主键，即 chunk id。
     */
    private String id;

    /**
     * 命中分块原文。
     */
    private String text;

    /**
     * 当前检索阶段的相关性分数。
     */
    private Float score;

    /**
     * 所属向量集合。
     */
    private String collectionName;

    /**
     * 所属文档 ID。
     */
    private String docId;

    /**
     * 分块在文档中的序号。
     */
    private Integer chunkIndex;

    /**
     * 文档名称，用于引用展示与提示词上下文。
     */
    private String docName;
}
