package org.example.testrag.rag.core.retrieval.bm25;

import org.example.testrag.common.convention.RetrievedChunk;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 内存 BM25 排序器。
 * <p>
 * 中文按单字和相邻二元词切分，英文/数字按连续字母数字串切分，
 * 因而无需额外分词服务即可对中英文混排内容做基础 BM25 检索。
 */
@Component
public class Bm25Ranker {

    private static final double K1 = 1.2;
    private static final double B = 0.75;

    public List<RetrievedChunk> rank(String query, List<RetrievedChunk> documents, int topK) {
        if (!StringUtils.hasText(query) || documents == null || documents.isEmpty() || topK <= 0) {
            return List.of();
        }

        List<String> queryTerms = tokenize(query).stream().distinct().toList();
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        List<IndexedDocument> indexed = new ArrayList<>();
        for (RetrievedChunk document : documents) {
            if (document == null || !StringUtils.hasText(document.getText())) {
                continue;
            }
            List<String> tokens = tokenize(document.getText());
            if (tokens.isEmpty()) {
                continue;
            }
            Map<String, Integer> frequencies = new HashMap<>();
            for (String token : tokens) {
                frequencies.merge(token, 1, Integer::sum);
            }
            indexed.add(new IndexedDocument(document, frequencies, tokens.size()));
        }
        if (indexed.isEmpty()) {
            return List.of();
        }

        double averageLength = indexed.stream()
                .mapToInt(IndexedDocument::length)
                .average()
                .orElse(0);
        Map<String, Integer> documentFrequency = new HashMap<>();
        for (IndexedDocument document : indexed) {
            for (String term : queryTerms) {
                if (document.frequencies().containsKey(term)) {
                    documentFrequency.merge(term, 1, Integer::sum);
                }
            }
        }

        List<ScoredDocument> scored = new ArrayList<>(indexed.size());
        for (IndexedDocument document : indexed) {
            double score = 0;
            for (String term : queryTerms) {
                int frequency = document.frequencies().getOrDefault(term, 0);
                if (frequency == 0) {
                    continue;
                }
                int df = documentFrequency.getOrDefault(term, 0);
                double idf = Math.log(1 + (indexed.size() - df + 0.5) / (df + 0.5));
                double lengthNorm = 1 - B + B * document.length() / averageLength;
                score += idf * frequency * (K1 + 1) / (frequency + K1 * lengthNorm);
            }
            if (score > 0 && Double.isFinite(score)) {
                scored.add(new ScoredDocument(document.chunk(), score));
            }
        }

        return scored.stream()
                .sorted(Comparator.comparingDouble(ScoredDocument::score).reversed()
                        .thenComparing(item -> item.chunk().getId(), Comparator.nullsLast(String::compareTo)))
                .limit(topK)
                .map(item -> item.chunk().toBuilder().score((float) item.score()).build())
                .toList();
    }

    static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        StringBuilder hanRun = new StringBuilder();

        for (int offset = 0; offset < normalized.length(); ) {
            int codePoint = normalized.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                flushWord(word, tokens);
                hanRun.appendCodePoint(codePoint);
                continue;
            }
            flushHan(hanRun, tokens);
            if (Character.isLetterOrDigit(codePoint) || codePoint == '_') {
                word.appendCodePoint(codePoint);
            } else {
                flushWord(word, tokens);
            }
        }
        flushWord(word, tokens);
        flushHan(hanRun, tokens);
        return tokens;
    }

    private static void flushWord(StringBuilder word, List<String> tokens) {
        if (!word.isEmpty()) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }

    private static void flushHan(StringBuilder run, List<String> tokens) {
        if (run.isEmpty()) {
            return;
        }
        int[] codePoints = run.codePoints().toArray();
        Set<String> emitted = new LinkedHashSet<>();
        for (int codePoint : codePoints) {
            emitted.add(new String(Character.toChars(codePoint)));
        }
        for (int i = 0; i + 1 < codePoints.length; i++) {
            emitted.add(new String(codePoints, i, 2));
        }
        tokens.addAll(emitted);
        run.setLength(0);
    }

    private record IndexedDocument(RetrievedChunk chunk,
                                   Map<String, Integer> frequencies,
                                   int length) {
    }

    private record ScoredDocument(RetrievedChunk chunk, double score) {
    }
}
