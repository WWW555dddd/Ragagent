package org.example.testrag.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 对象存储配置
 * <p>
 * 与其他后端选型同构，通过 {@code type} 在 S3 兼容存储（RustFS）与阿里云 OSS 间切换。
 * 所有知识库文档共用一个全局桶 {@code kbBucket}，每个知识库对应桶内一个目录（key 前缀 = collectionName）；
 * 多模态资产落公共读桶 {@code assetBucket}
 */
@Data
@Component
@ConfigurationProperties(prefix = "rag.storage")
public class RagStorageProperties {

    /**
     * 存储后端类型：s3（RustFS，默认）/ oss（阿里云）
     */
    private String type = "s3";

    /**
     * 全局知识库桶：所有知识库文档共用，按 collectionName 目录隔离
     * <p>私有桶，文档仅服务端 openStream 读取，不对外直连
     */
    private String kbBucket = "testrag-sources";

    /**
     * 多模态资产桶：PDF 抽出的图片等，公共读，供浏览器匿名直连预览
     */
    private String assetBucket = "testrag-assets";

    /**
     * S3 兼容存储配置（type=s3 生效）
     */
    private S3 s3 = new S3();

    /**
     * 阿里云 OSS 配置（type=oss 生效；本步未实现 OSS 分支，仅保留配置结构）
     */
    private Oss oss = new Oss();

    @Data
    public static class S3 {

        /**
         * S3 服务端点，如 RustFS 的 http://localhost:9000
         */
        private String endpoint;

        /**
         * 访问密钥 ID
         */
        private String accessKey;

        /**
         * 访问密钥
         */
        private String secretKey;

        /**
         * 区域，S3 兼容存储通常任填，默认 us-east-1
         */
        private String region = "us-east-1";

        /**
         * 是否强制 path-style 寻址：RustFS 需为 true
         */
        private boolean pathStyle = true;

        /**
         * 浏览器可直连的公开基址，内外网端点不同时配置；留空回退 endpoint
         */
        private String publicUrl;

        /**
         * 公开基址：留空时回退 endpoint
         */
        public String resolvePublicUrl() {
            return StringUtils.hasText(publicUrl) ? publicUrl : endpoint;
        }
    }

    @Data
    public static class Oss {

        private String endpoint;

        private String accessKey;

        private String secretKey;

        private String region;

        private String publicUrl;
    }
}
