package org.example.testrag.rag.core.graph;

import org.springframework.util.StringUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LightRAG file_source 与业务 collection、docId 的双向映射。
 */
public record GraphFileSource(String collectionName, String docId) {

    /**
     * 从右侧最后一个下划线切分，collection 名可以包含下划线。
     */
    private static final Pattern FORMAT =
            Pattern.compile("^(.+)_([A-Za-z0-9-]+)((?:\\.[A-Za-z0-9]+)*)$");

    public static String encode(String collectionName, String docId) {
        return collectionName + "_" + docId;
    }

    public static GraphFileSource parse(String filePath) {
        if (!StringUtils.hasText(filePath)) {
            return null;
        }
        String baseName = filePath.substring(filePath.lastIndexOf('/') + 1);
        Matcher matcher = FORMAT.matcher(baseName);
        if (!matcher.matches()) {
            return null;
        }
        return new GraphFileSource(matcher.group(1), matcher.group(2));
    }
}
