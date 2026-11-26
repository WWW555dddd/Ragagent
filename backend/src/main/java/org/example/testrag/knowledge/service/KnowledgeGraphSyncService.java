package org.example.testrag.knowledge.service;

/**
 * 将已入库、已分块的文档补录到知识图谱。
 */
public interface KnowledgeGraphSyncService {

    GraphSyncResult syncKnowledgeBase(String kbId);

    record GraphSyncResult(int documentCount, int chunkCount, int skippedDocumentCount) {
    }
}
