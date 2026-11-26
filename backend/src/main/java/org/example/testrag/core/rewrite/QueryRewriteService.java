package org.example.testrag.core.rewrite;

/**
 * 问答检索前的关键词改写服务。
 */
public interface QueryRewriteService {

    QueryRewriteResult rewrite(String question);
}
