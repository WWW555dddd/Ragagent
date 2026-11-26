package org.example.testrag.common.convention;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;

/**
 * 检索块去重键：优先使用 chunk id，缺失时退化为文本 SHA-256。
 */
public final class RetrievedChunkKey {

    private RetrievedChunkKey() {
    }

    public static String of(RetrievedChunk chunk) {
        if (chunk == null) {
            return "";
        }
        return StrUtil.isNotBlank(chunk.getId())
                ? chunk.getId()
                : DigestUtil.sha256Hex(chunk.getText() == null ? "" : chunk.getText());
    }
}
