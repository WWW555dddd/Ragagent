package org.example.testrag.rag.core.retrieval.bm25;

import org.example.testrag.common.convention.RetrievedChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Bm25RankerTest {

    private final Bm25Ranker ranker = new Bm25Ranker();

    @Test
    void shouldRankChineseAndEnglishTermsWithBm25() {
        List<RetrievedChunk> documents = List.of(
                chunk("leave", "员工年假申请需提前一天提交，年度年假为十天。"),
                chunk("expense", "差旅报销需要提交发票和审批单。"),
                chunk("rag", "RAG retrieval combines vector search and BM25."));

        List<RetrievedChunk> result = ranker.rank("年假有几天", documents, 2);

        assertThat(result).isNotEmpty();
        assertThat(result.get(0).getId()).isEqualTo("leave");
        assertThat(result.get(0).getScore()).isPositive();
    }

    @Test
    void shouldReturnEmptyWhenNoTermMatches() {
        List<RetrievedChunk> result = ranker.rank(
                "完全不存在的主题",
                List.of(chunk("leave", "员工年假申请流程")),
                5);

        assertThat(result).isEmpty();
    }

    private RetrievedChunk chunk(String id, String text) {
        return RetrievedChunk.builder().id(id).text(text).build();
    }
}
