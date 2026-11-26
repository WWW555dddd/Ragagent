# 复刻提示词：对象存储真实接入（testrag · 页面2 · 功能8 真实落盘）
## 0. 任务目标
把 testrag 的 upload 桩（`LoggingFileStorageService` ，返回`stub://` 占位、不真实落盘）升级为 真实落盘 RustFS（S3 兼容协议） ，一比一复刻 ragent 的对象存储链路：

- 新增底层 SPI`ObjectStorageClient` + S3 实现`S3ObjectStorageClient` （预签名 URL + HttpURLConnection 零堆流式上传）
- 新增`RagStorageProperties` （`rag.storage` 配置绑定）+`StorageClientConfig` （`S3Client` /`S3Presigner` Bean）
- 新增`StorageInitializer` （启动时用 Redisson 分布式锁幂等建桶 + 资产桶下发公共读策略）
- 新增`DisplayType` （展示类型枚举，扩展名优先的权威映射）
- 新增`DefaultFileStorageService` 替换桩，实现 namespace/key 组装、桶语义归属、Tika 类型探测、`StoredFileDTO` 装配
- `FileStorageService` 接口由"页面1 裁剪版"扩容为 ragent 全量签名（为后续预览/源文件下载/资产上传预留）
## 0.1 本次改动点（相对上一版）
位置 旧 新 知识库桶名 `ragent-sources` `testrag-sources` 资产桶名 `ragent-assets` `testrag-assets` `application.yml` 的`kb-bucket` /`asset-bucket` `ragent-*` `testrag-*` `RagStorageProperties` 两个默认值 `ragent-*` `testrag-*` `StorageInitializer` Redis 锁前缀 `ragent:storage:bucket:init:` `testrag:storage:bucket:init:` `DefaultFileStorageService` Redis 锁前缀 `ragent:kb:space:init:` `testrag:kb:space:init:`
 说明：RustFS 里已存在的`ragent-sources` /`ragent-assets` 属于 ragent 蓝本项目， 保留不动 ；testrag 启用后由`StorageInitializer` 自动创建自己的`testrag-sources` /`testrag-assets` 两桶，互不干扰。
## 1. 包名映射（硬约束）
ragent testrag `com.nageoffer.ai.ragent.rag.util` `org.example.testrag.rag.util` `com.nageoffer.ai.ragent.rag.config` `org.example.testrag.rag.config` `com.nageoffer.ai.ragent.rag.core.storage` `org.example.testrag.rag.core.storage` `com.nageoffer.ai.ragent.rag.service` `org.example.testrag.rag.service` `com.nageoffer.ai.ragent.rag.service.impl` `org.example.testrag.rag.service.impl` `com.nageoffer.ai.ragent.framework.exception.ServiceException` `org.example.testrag.common.convention.exception.ServiceException`
 其余 import（`cn.hutool.core.lang.Assert` 、AWS SDK、Redisson、Tika、Spring）原样保留。 不写`@LogRecord` 、不写`bizChangeLogContext` （testrag 永久不引入变更审计框架）。
## 2. 文件清单
# 文件 动作 1 `rag/util/DisplayType.java` 新增 2 `rag/config/RagStorageProperties.java` 新增（默认桶名`testrag-*` ） 3 `rag/core/storage/ObjectStorageClient.java` 新增 4 `rag/core/storage/S3ObjectStorageClient.java` 新增 5 `rag/config/StorageClientConfig.java` 新增 6 `rag/config/StorageInitializer.java` 新增（锁前缀`testrag:` ） 7 `rag/service/FileStorageService.java` 改写为全量接口 8 `rag/service/impl/DefaultFileStorageService.java` 新增（锁前缀`testrag:` ） 9 `rag/service/impl/LoggingFileStorageService.java` 删除 （保留会与 Default 冲突成双 Bean） 10 `pom.xml` 追加`tika-core` 依赖 11 `application.yml` 改桶名注释/值（`testrag-*` ）

## 3. 前置依赖（pom.xml）
`backend/pom.xml` 现状：`software.amazon.awssdk:s3` （2.40.2）、`redisson-spring-boot-starter` 、`hutool-all` 、`spring-boot-starter-web` 均 已存在 ；`tika-bom` （3.2.3）已在`<dependencyManagement>` 导入，但 尚无 tika 依赖 。在`s3` 依赖块之后追加：

XML

1
2
3
4
5

`<!-- 文件类型探测：Tika（仅用 detect() 读流前几 KB，tika-core 足够） -->
<dependency>
    <groupId>org.apache.tika</groupId>
    <artifactId>tika-core</artifactId>
</dependency>`

诚实标注 ：

- `tika-parsers-standard-package` （PDF/DOCX/Markdown 实际解析）本步 不加 ，留到「阶段6 抽取/分块」再引；本步只需`org.apache.tika.Tika#detect` 。
- `aliyun-sdk-oss` 不引入 （OSS 分支本步不实现，见 §15）。
- 若启动报`Unable to load an HTTP implementation` ，才追加`software.amazon.awssdk:apache-client` （ragent 仅靠`s3` 即可运行，apache-client 由其传递带入，通常无需手动加）。
## 4. application.yml 改动（桶名 + 注释）
`backend/src/main/resources/application.yml` 的`rag.storage` 块改为：

YAML

1
2
3
4
5
6
7
8
9
10
11
12
13

`rag:
  # 对象存储：S3 兼容（RustFS），文档上传/预览/源文件下载
  storage:
    type: s3
    kb-bucket: testrag-sources        # 知识库私有桶，按 collectionName 分目录
    asset-bucket: testrag-assets      # 公共读资产桶，图片等浏览器直连预览
    s3:
      endpoint: http://localhost:9000
      access-key: rustfsadmin
      secret-key: rustfsadmin
      region: us-east-1
      path-style: true
      public-url:                     # 内外网端点不同时配置，留空回退 endpoint`
 两个`testrag-*` 桶会在服务启动时由`StorageInitializer` 自动创建（`asset-bucket` 会额外下发匿名只读策略），无需手工建桶。
## 5. 文件 1：rag/util/DisplayType.java（新增）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89
90
91
92
93
94
95
96
97
98
99
100
101
102
103
104
105
106
107
108
109
110
111
112
113
114
115
116
117
118
119
120
121
122
123
124
125
126
127
128
129
130
131
132
133
134
135
136
137
138
139
140
141
142
143
144
145
146
147
148
149
150
151
152
153
154
155
156
157
158
159
160
161
162
163
164
165
166
167
168
169
170
171
172
173
174
175
176
177
178
179
180
181
182
183
184

`package org.example.testrag.rag.util;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 展示类型：文件在界面上的短标签，唯一产生点 {@link #of(String, String)}，上传时算一次落库
 * <p>
 * 展示语义的权威源是上传时的扩展名，字节语义的权威源是 MIME 探测，两者不得互相导出——
 * {@code .md} 按字节探测通常只得到 {@code text/plain}，展示标签若从 MIME 反推，用户上传的
 * "规范.md"在界面上就会显示成 txt；此枚举永不参与路由，解析器与分块器的选择只认 MIME
 */
public enum DisplayType {

    PDF("pdf"),
    WORD("doc"),
    WORD_X("docx"),
    PPT("ppt"),
    PPT_X("pptx"),
    EXCEL("xls"),
    EXCEL_X("xlsx"),
    CSV("csv"),
    MARKDOWN("markdown"),
    TEXT("txt"),
    HTML("html"),
    JSON("json"),
    XML("xml"),
    RTF("rtf"),
    PNG("png"),
    JPG("jpg"),
    SVG("svg"),

    /**
     * 兜底：认不出一律 other，不回落成原始 MIME 字符串（落库列是 {@code VARCHAR(16)}）
     */
    OTHER("other");

    /**
     * 扩展名 → 展示类型，权威映射
     */
    private static final Map<String, DisplayType> BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", PDF),
            Map.entry("doc", WORD),
            Map.entry("docx", WORD_X),
            Map.entry("ppt", PPT),
            Map.entry("pptx", PPT_X),
            Map.entry("xls", EXCEL),
            Map.entry("xlsx", EXCEL_X),
            Map.entry("csv", CSV),
            Map.entry("md", MARKDOWN),
            Map.entry("markdown", MARKDOWN),
            Map.entry("txt", TEXT),
            Map.entry("text", TEXT),
            Map.entry("html", HTML),
            Map.entry("htm", HTML),
            Map.entry("json", JSON),
            Map.entry("xml", XML),
            Map.entry("rtf", RTF),
            Map.entry("png", PNG),
            Map.entry("jpg", JPG),
            Map.entry("jpeg", JPG),
            Map.entry("svg", SVG)
    );

    /**
     * MIME → 展示类型，仅在没有扩展名时兜底使用
     */
    private static final Map<String, DisplayType> BY_MIME = Map.ofEntries(
            Map.entry("application/pdf", PDF),
            Map.entry("application/x-pdf", PDF),
            Map.entry("application/msword", WORD),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", WORD_X),
            Map.entry("application/vnd.ms-powerpoint", PPT),
            Map.entry("application/vnd.openxmlformats-officedocument.presentationml.presentation", PPT_X),
            Map.entry("application/vnd.ms-excel", EXCEL),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", EXCEL_X),
            Map.entry("text/csv", CSV),
            Map.entry("text/markdown", MARKDOWN),
            Map.entry("text/x-markdown", MARKDOWN),
            Map.entry("text/plain", TEXT),
            Map.entry("text/html", HTML),
            Map.entry("application/json", JSON),
            Map.entry("application/xml", XML),
            Map.entry("application/rtf", RTF),
            Map.entry("image/png", PNG),
            Map.entry("image/jpeg", JPG),
            Map.entry("image/svg+xml", SVG)
    );

    /**
     * 表格类判定：前后端共用这一份，不各自维护扩展名列表
     */
    private static final Set<DisplayType> TABULAR = Set.of(EXCEL, EXCEL_X, CSV);

    private final String code;

    DisplayType(String code) {
        this.code = code;
    }

    @JsonValue
    public String getCode() {
        return code;
    }

    /**
     * 是否表格类文件
     */
    public boolean isTabular() {
        return TABULAR.contains(this);
    }

    /**
     * 该展示类型的全部扩展名，反查 {@link #BY_EXTENSION} 下发给前端做界面判定
     * <p>
     * 每个类型的 code 本身就是它扩展名集合的成员（{@code markdown ∈ {md, markdown}}、
     * {@code jpg ∈ {jpg, jpeg}}），故拿落库的 {@code fileType} 或原始扩展名来比这份清单结果都对
     */
    public Set<String> extensions() {
        Set<String> result = new TreeSet<>();
        BY_EXTENSION.forEach((extension, type) -> {
            if (type == this) {
                result.add(extension);
            }
        });
        return result;
    }

    /**
     * 唯一产生点：扩展名优先，无扩展名时才看 MIME，都认不出就是 {@link #OTHER}
     */
    public static DisplayType of(String filename, String mimeType) {
        DisplayType byExtension = BY_EXTENSION.get(extractExtension(filename));
        if (byExtension != null) {
            return byExtension;
        }
        return BY_MIME.getOrDefault(normalizeMime(mimeType), OTHER);
    }

    /**
     * 反解落库值，未知一律 {@link #OTHER}
     */
    public static DisplayType from(String code) {
        if (code == null || code.isBlank()) {
            return OTHER;
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (DisplayType type : values()) {
            if (type.code.equals(normalized)) {
                return type;
            }
        }
        return OTHER;
    }

    private static String extractExtension(String filename) {
        if (filename == null) {
            return "";
        }
        String name = filename.trim();
        int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (separator >= 0 && separator + 1 < name.length()) {
            name = name.substring(separator + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeMime(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "";
        }
        String normalized = mimeType.trim().toLowerCase(Locale.ROOT);
        int semicolon = normalized.indexOf(';');
        return semicolon >= 0 ? normalized.substring(0, semicolon).trim() : normalized;
    }
}`

## 6. 文件 2：rag/config/RagStorageProperties.java（新增，默认桶名 testrag-*）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89
90
91
92
93
94
95
96
97
98
99
100

`package org.example.testrag.rag.config;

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
}`

## 7. 文件 3：rag/core/storage/ObjectStorageClient.java（新增）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77

`package org.example.testrag.rag.core.storage;

import java.io.InputStream;

/**
 * 对象存储底层 SPI：只认 (bucket, key) 裸操作，不感知 namespace、key 组装与业务 DTO
 * <p>
 * S3 兼容存储（RustFS）实现由 {@code rag.storage.type} 通过 {@code @ConditionalOnProperty} 注册。
 * 命名空间/key 组装、桶归属、类型探测等后端无关逻辑收敛在
 * {@link org.example.testrag.rag.service.impl.DefaultFileStorageService}，本接口只负责与具体存储对话
 */
public interface ObjectStorageClient {

    /**
     * 流式上传（低内存）
     * <p>
     * S3 实现用预签名 URL + HttpURLConnection 零堆流式。不保证自动重试，失败需业务层重试
     *
     * @param bucket      桶名
     * @param key         对象键
     * @param content     内容流
     * @param size        内容字节数
     * @param contentType 已探测好的内容类型
     */
    void streamPut(String bucket, String key, InputStream content, long size, String contentType);

    /**
     * 可靠上传（SDK 原生，带自动重试）
     * <p>
     * 网络抖动/超时自动重发，代价是可能将 payload 缓冲到堆内存；适用于小文件或对可靠性敏感的场景
     */
    void reliablePut(String bucket, String key, InputStream content, long size, String contentType);

    /**
     * 打开对象读取流，调用方负责关闭
     */
    InputStream getObject(String bucket, String key);

    /**
     * 删除单个对象（幂等）
     */
    void deleteObject(String bucket, String key);

    /**
     * 按前缀分页列举并批量删除（幂等），用于删除知识库目录
     *
     * @param bucket 桶名
     * @param prefix key 前缀，如 {@code {collectionName}/}
     */
    void deleteByPrefix(String bucket, String prefix);

    /**
     * 判断对象是否存在
     */
    boolean objectExists(String bucket, String key);

    /**
     * 判断桶是否存在
     */
    boolean bucketExists(String bucket);

    /**
     * 创建桶（幂等：已存在视为成功）
     */
    void createBucket(String bucket);

    /**
     * 给桶下发公共读策略（幂等），使桶内对象可被浏览器匿名直连预览
     */
    void setBucketPublicRead(String bucket);

    /**
     * 拼装浏览器可直连的公开 URL
     * <p>S3/RustFS 为 path-style（{@code {base}/{bucket}/{key}}）
     */
    String buildPublicUrl(String bucket, String key);
}`

## 8. 文件 4：rag/core/storage/S3ObjectStorageClient.java（新增）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89
90
91
92
93
94
95
96
97
98
99
100
101
102
103
104
105
106
107
108
109
110
111
112
113
114
115
116
117
118
119
120
121
122
123
124
125
126
127
128
129
130
131
132
133
134
135
136
137
138
139
140
141
142
143
144
145
146
147
148
149
150
151
152
153
154
155
156
157
158
159
160
161
162
163
164
165
166
167
168
169
170
171
172
173
174
175
176
177
178
179
180
181
182
183
184
185
186
187
188
189
190
191
192
193
194
195
196
197
198
199
200
201
202
203
204
205
206
207
208
209
210
211
212
213
214
215
216
217
218
219
220
221
222
223
224
225
226
227
228
229
230
231
232
233
234
235
236
237
238
239
240
241
242

`package org.example.testrag.rag.core.storage;

import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.rag.config.RagStorageProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * S3 兼容存储（RustFS）的 {@link ObjectStorageClient} 实现
 * <p>
 * {@code rag.storage.type=s3}（默认）时注册。只承接裸 S3 逻辑，不含 namespace/key 组装与 DTO 装配
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "rag.storage.type", havingValue = "s3", matchIfMissing = true)
public class S3ObjectStorageClient implements ObjectStorageClient {

    private static final Duration PRESIGN_DURATION = Duration.ofMinutes(10);
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 60_000;

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;

    /**
     * 浏览器可直连的对象存储基址，默认回退内部 endpoint
     */
    private final String publicBaseUrl;

    public S3ObjectStorageClient(S3Client s3Client, S3Presigner s3Presigner, RagStorageProperties properties) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.publicBaseUrl = properties.getS3().resolvePublicUrl();
    }

    /**
     * 通过 S3Presigner 生成预签名 URL，配合 HttpURLConnection 流式上传
     * <p>
     * 为什么不用 SDK 的 putObject / S3TransferManager？
     * AWS SDK v2 的同步/异步上传 API 都会在 SigV4 签名管线中将 payload 缓冲到堆内存（即使 RequestBody.fromFile）
     * <p>
     * 预签名 URL 将鉴权信息编码到 URL 查询参数中，payload 使用 UNSIGNED-PAYLOAD，
     * 不需要预读内容计算 SHA-256。HttpURLConnection.setFixedLengthStreamingMode
     * 保证请求体流式发送，全程堆内存占用仅为内部 buffer 大小
     */
    @Override
    @SneakyThrows
    public void streamPut(String bucket, String key, InputStream content, long size, String contentType) {
        // 1. 生成预签名 URL（纯 CPU 计算，无 IO）
        PresignedPutObjectRequest presignedReq = s3Presigner.presignPutObject(p -> p
                .signatureDuration(PRESIGN_DURATION)
                .putObjectRequest(PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .build()));

        // 2. 流式上传
        streamPutViaPresignedUrl(presignedReq, content, size, contentType);
    }

    @Override
    public void reliablePut(String bucket, String key, InputStream content, long size, String contentType) {
        s3Client.putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromInputStream(content, size));
    }

    @Override
    public InputStream getObject(String bucket, String key) {
        return s3Client.getObject(b -> b.bucket(bucket).key(key));
    }

    @Override
    public void deleteObject(String bucket, String key) {
        s3Client.deleteObject(b -> b.bucket(bucket).key(key));
    }

    @Override
    public void deleteByPrefix(String bucket, String prefix) {
        if (!bucketExists(bucket)) {
            // 幂等：桶不存在视为前缀已清空
            return;
        }

        // 分页列举前缀下所有对象并批量删除
        String continuationToken = null;
        int cleared = 0;
        do {
            ListObjectsV2Request listReq = ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(prefix)
                    .continuationToken(continuationToken)
                    .build();
            ListObjectsV2Response listResp = s3Client.listObjectsV2(listReq);

            List<ObjectIdentifier> toDelete = listResp.contents().stream()
                    .map(S3Object::key)
                    .map(k -> ObjectIdentifier.builder().key(k).build())
                    .toList();
            if (!toDelete.isEmpty()) {
                s3Client.deleteObjects(b -> b.bucket(bucket).delete(Delete.builder().objects(toDelete).build()));
                cleared += toDelete.size();
            }

            continuationToken = Boolean.TRUE.equals(listResp.isTruncated()) ? listResp.nextContinuationToken() : null;
        } while (continuationToken != null);

        log.info("已清空前缀 bucket={}, prefix={}, 对象数={}", bucket, prefix, cleared);
    }

    @Override
    public boolean objectExists(String bucket, String key) {
        try {
            s3Client.headObject(b -> b.bucket(bucket).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public boolean bucketExists(String bucket) {
        try {
            s3Client.headBucket(b -> b.bucket(bucket));
            return true;
        } catch (NoSuchBucketException e) {
            return false;
        } catch (S3Exception e) {
            // RustFS/S3 对不存在的 bucket 可能返回 404 而非 NoSuchBucketException
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public void createBucket(String bucket) {
        try {
            s3Client.createBucket(b -> b.bucket(bucket));
        } catch (BucketAlreadyOwnedByYouException e) {
            // 幂等：已拥有视为成功
        }
    }

    @Override
    public void setBucketPublicRead(String bucket) {
        // 匿名只读策略：允许任意 Principal GetObject,使桶内对象可被浏览器直连预览
        String policy = """
                {"Version":"2012-10-17","Statement":[{"Effect":"Allow",\
                "Principal":{"AWS":["*"]},"Action":["s3:GetObject"],\
                "Resource":["arn:aws:s3:::%s/*"]}]}""".formatted(bucket);
        s3Client.putBucketPolicy(b -> b.bucket(bucket).policy(policy));
    }

    @Override
    public String buildPublicUrl(String bucket, String key) {
        String base = publicBaseUrl.endsWith("/")
                ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1)
                : publicBaseUrl;
        return base + "/" + bucket + "/" + key;
    }

    /**
     * 使用预签名 URL 执行 HTTP PUT 流式上传
     */
    private void streamPutViaPresignedUrl(PresignedPutObjectRequest presignedReq,
                                          InputStream inputStream,
                                          long size,
                                          String contentType) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) presignedReq.url().openConnection();
        try {
            conn.setDoOutput(true);
            conn.setRequestMethod("PUT");
            conn.setFixedLengthStreamingMode(size);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);

            presignedReq.signedHeaders()
                    .forEach((k, vs) -> vs.forEach(v -> conn.addRequestProperty(k, v)));

            if (contentType != null && !contentType.isBlank()) {
                conn.setRequestProperty("Content-Type", contentType);
            }

            try (OutputStream out = conn.getOutputStream()) {
                inputStream.transferTo(out);
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String errorBody = readErrorStream(conn);
                throw new IOException(String.format(
                        "S3 流式上传失败: HTTP %d, url=%s, body=%s",
                        code, presignedReq.url(), errorBody));
            }
        } finally {
            conn.disconnect();
        }
    }

    private String readErrorStream(HttpURLConnection conn) {
        try (InputStream err = conn.getErrorStream()) {
            return err != null ? new String(err.readAllBytes(), StandardCharsets.UTF_8) : "(empty)";
        } catch (IOException e) {
            return "(read error: " + e.getMessage() + ")";
        }
    }
}`

## 9. 文件 5：rag/config/StorageClientConfig.java（新增） 诚实标注 ：只注册 S3 分支（`S3Client` +`S3Presigner` ）。OSS 的`OSS` Bean 本步不写 ——testrag 未引入`aliyun-sdk-oss` ，写了无法编译；`type=oss` 分支整体后置。
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54

`package org.example.testrag.rag.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

/**
 * 对象存储客户端配置
 * <p>
 * 依 {@code rag.storage.type} 注册：s3（RustFS，默认）注册 {@link S3Client} + {@link S3Presigner}。
 * 与其对应的 {@code ObjectStorageClient} 实现按同一条件注册
 */
@Configuration
public class StorageClientConfig {

    @Bean
    @ConditionalOnProperty(name = "rag.storage.type", havingValue = "s3", matchIfMissing = true)
    public S3Client s3Client(RagStorageProperties properties) {
        RagStorageProperties.S3 s3 = properties.getS3();
        return S3Client.builder()
                .endpointOverride(URI.create(s3.getEndpoint()))
                .region(Region.of(s3.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey())))
                .forcePathStyle(s3.isPathStyle())
                .build();
    }

    /**
     * S3 预签名器：签名在 URL query 参数中完成，配合 HttpURLConnection 实现零堆内存的流式上传
     */
    @Bean
    @ConditionalOnProperty(name = "rag.storage.type", havingValue = "s3", matchIfMissing = true)
    public S3Presigner s3Presigner(RagStorageProperties properties) {
        RagStorageProperties.S3 s3 = properties.getS3();
        return S3Presigner.builder()
                .endpointOverride(URI.create(s3.getEndpoint()))
                .region(Region.of(s3.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey())))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(s3.isPathStyle())
                        .build())
                .build();
    }
}`

## 10. 文件 6：rag/config/StorageInitializer.java（新增，锁前缀 testrag:）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84

`package org.example.testrag.rag.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.core.storage.ObjectStorageClient;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 对象存储桶启动初始化器
 * <p>
 * 系统启动时自动创建两个全局桶，免去运维手动建桶/配权限：
 * <ul>
 *   <li>知识库桶 {@code rag.storage.kb-bucket}：私有，承载所有知识库文档，按 collectionName 目录隔离</li>
 *   <li>资产桶 {@code rag.storage.asset-bucket}：公共读，PDF 抽出的图片等需被浏览器匿名直连预览</li>
 * </ul>
 * 集群环境下用 Redisson 分布式锁保证只建一次：先判断是否存在 → 拿锁 → 双重检查 → 建桶
 * <p>
 * 失败策略：快速失败，存储 / Redis 不可用时让异常向上抛，启动即暴露问题
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StorageInitializer {

    private static final String LOCK_KEY_PREFIX = "testrag:storage:bucket:init:";
    private static final long LOCK_WAIT_SECONDS = 30;

    private final ObjectStorageClient objectStorageClient;
    private final RedissonClient redissonClient;
    private final RagStorageProperties properties;

    @PostConstruct
    public void initBuckets() {
        ensureBucket(properties.getKbBucket(), false);
        ensureBucket(properties.getAssetBucket(), true);
    }

    private void ensureBucket(String bucket, boolean publicRead) {
        ensureBucketExists(bucket);
        if (publicRead) {
            // 幂等下发公共读：无论新建还是已存在，都保证桶内对象可被浏览器匿名直连预览
            objectStorageClient.setBucketPublicRead(bucket);
            log.info("对象存储桶就绪（公共读）bucket={}", bucket);
        } else {
            log.info("对象存储桶就绪 bucket={}", bucket);
        }
    }

    private void ensureBucketExists(String bucket) {
        if (objectStorageClient.bucketExists(bucket)) {
            return;
        }

        RLock lock = redissonClient.getLock(LOCK_KEY_PREFIX + bucket);
        boolean locked;
        try {
            locked = lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("对象存储桶初始化获取分布式锁被中断 bucket=" + bucket);
        }
        if (!locked) {
            throw new ServiceException("对象存储桶初始化获取分布式锁超时 bucket=" + bucket);
        }

        try {
            if (objectStorageClient.bucketExists(bucket)) {
                return;
            }
            objectStorageClient.createBucket(bucket);
            log.info("对象存储桶创建成功 bucket={}", bucket);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}`

## 11. 文件 7：rag/service/FileStorageService.java（改写为全量接口）
将现有裁剪版接口替换为 ragent 全量签名（10 个方法），为预览/源文件下载/资产上传预留：

Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89
90
91
92
93
94

`package org.example.testrag.rag.service;

import org.example.testrag.rag.dto.StoredFileDTO;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

/**
 * 文件存储服务：后端无关的高层门面
 * <p>
 * 所有知识库文档共用一个全局桶，按 {@code namespace}（= 知识库 collectionName）划分目录（key 前缀）；
 * 多模态资产落公共读资产桶。底层通过 {@link org.example.testrag.rag.core.storage.ObjectStorageClient}
 * 在 S3 兼容存储间切换，业务代码只依赖本接口
 * <p>
 * 存储引用（{@link StoredFileDTO#getUrl()} / 文档 file_url）只保留裸 key（如 {@code {namespace}/{uuid}.ext}）：
 * 桶是部署级配置常量、不写进数据，读写时按操作语义回退到对应桶（文档→知识库桶，资产→资产桶）
 */
public interface FileStorageService {

    /**
     * 上传知识库文档（流式，低内存）
     * <p>写入全局知识库桶，对象 key = {@code {namespace}/{uuid}.{ext}}
     * 不具备 SDK 内置自动重试能力，失败需业务层自行重试
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    StoredFileDTO upload(String namespace, MultipartFile file);

    /**
     * 上传知识库文档（流式，低内存）
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    StoredFileDTO upload(String namespace, InputStream content, long size, String originalFilename, String contentType);

    /**
     * 上传知识库文档（流式，低内存）
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    StoredFileDTO upload(String namespace, byte[] content, String originalFilename, String contentType);

    /**
     * 上传知识库文档（SDK 原生，带自动重试）
     * <p>具备自动重试机制，代价是可能将 payload 缓冲到堆内存；适用于小文件或对可靠性敏感的场景
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    StoredFileDTO reliableUpload(String namespace, InputStream content, long size, String originalFilename, String contentType);

    /**
     * 上传多模态资产（公共读）
     * <p>写入资产桶，供 {@link #getPublicUrl} 转成浏览器可匿名直连的预览 URL
     */
    StoredFileDTO uploadAsset(byte[] content, String originalFilename, String contentType);

    /**
     * 打开我方文档的输入流（落知识库桶）
     *
     * @param key 对象裸 key（如 {@code {namespace}/{uuid}.ext}）
     */
    InputStream openStream(String key);

    /**
     * 删除我方文档（落知识库桶）
     *
     * @param key 对象裸 key
     */
    void deleteByUrl(String key);

    /**
     * 把我方资产裸 key 转为浏览器可匿名直连的公开预览 URL（落资产桶）
     * <p>要求资产桶已开公共读，仅用于多模态资产等可公开预览的对象
     *
     * @param key 资产对象裸 key
     * @return 公开 HTTP URL
     */
    String getPublicUrl(String key);

    /**
     * 创建知识库空间（幂等）：在全局知识库桶下建立目录（写 {@code {namespace}/} 标记对象）
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    void createKnowledgeSpace(String namespace);

    /**
     * 删除知识库空间（幂等）：清空全局知识库桶下 {@code {namespace}/} 前缀的所有对象
     * <p>只删该知识库目录，绝不删桶
     *
     * @param namespace 知识库命名空间（collectionName）
     */
    void deleteKnowledgeSpace(String namespace);
}`

## 12. 文件 8：rag/service/impl/DefaultFileStorageService.java（新增，锁前缀 testrag:）
Java

1
2
3
4
5
6
7
8
9
10
11
12
13
14
15
16
17
18
19
20
21
22
23
24
25
26
27
28
29
30
31
32
33
34
35
36
37
38
39
40
41
42
43
44
45
46
47
48
49
50
51
52
53
54
55
56
57
58
59
60
61
62
63
64
65
66
67
68
69
70
71
72
73
74
75
76
77
78
79
80
81
82
83
84
85
86
87
88
89
90
91
92
93
94
95
96
97
98
99
100
101
102
103
104
105
106
107
108
109
110
111
112
113
114
115
116
117
118
119
120
121
122
123
124
125
126
127
128
129
130
131
132
133
134
135
136
137
138
139
140
141
142
143
144
145
146
147
148
149
150
151
152
153
154
155
156
157
158
159
160
161
162
163
164
165
166
167
168
169
170
171
172
173
174
175
176
177
178
179
180
181
182
183
184
185
186
187
188
189
190
191
192
193
194
195
196
197
198
199
200
201
202
203
204
205
206
207
208
209
210
211
212
213
214
215
216
217
218
219
220
221
222
223
224
225
226
227
228
229
230

`package org.example.testrag.rag.service.impl;

import cn.hutool.core.lang.Assert;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.rag.config.RagStorageProperties;
import org.example.testrag.rag.core.storage.ObjectStorageClient;
import org.example.testrag.rag.dto.StoredFileDTO;
import org.example.testrag.rag.service.FileStorageService;
import org.example.testrag.rag.util.DisplayType;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 后端无关的文件存储实现
 * <p>
 * 负责 namespace/key 组装、桶的语义归属（私有文档 → kbBucket，公共资产 → assetBucket）、Tika 类型探测
 * 与 {@link StoredFileDTO} 装配，底层裸操作委托给 {@link ObjectStorageClient}（S3 兼容，RustFS）；
 * 存储引用只保留裸 key，桶是部署级配置常量、不写进数据，改桶名不会令历史引用失联
 */
@Slf4j
@Service
public class DefaultFileStorageService implements FileStorageService {

    private static final Tika TIKA = new Tika();
    private static final String LOCK_KEY_PREFIX = "testrag:kb:space:init:";
    private static final long LOCK_WAIT_SECONDS = 30;

    private final ObjectStorageClient objectStorageClient;
    private final RedissonClient redissonClient;
    private final String kbBucket;
    private final String assetBucket;

    public DefaultFileStorageService(ObjectStorageClient objectStorageClient,
                                     RedissonClient redissonClient,
                                     RagStorageProperties properties) {
        this.objectStorageClient = objectStorageClient;
        this.redissonClient = redissonClient;
        this.kbBucket = properties.getKbBucket();
        this.assetBucket = properties.getAssetBucket();
    }

    @Override
    @SneakyThrows
    public StoredFileDTO upload(String namespace, MultipartFile file) {
        validateNamespace(namespace);
        Assert.isFalse(file == null || file.isEmpty(), "上传文件不能为空");

        String originalFilename = file.getOriginalFilename();
        long size = file.getSize();

        // TIKA 只读流的前几 KB 来探测类型，不会加载整个文件
        String detectedContentType;
        try (InputStream is = file.getInputStream()) {
            detectedContentType = TIKA.detect(is, originalFilename);
        }

        // MultipartFile.getInputStream() 每次调用都返回新流（从底层临时文件重新打开），无需再创建临时文件
        try (InputStream is = file.getInputStream()) {
            String key = documentKey(namespace, originalFilename);
            objectStorageClient.streamPut(kbBucket, key, is, size, detectedContentType);
            return buildStoredFileDTO(key, originalFilename, detectedContentType, size);
        }
    }

    @Override
    @SneakyThrows
    public StoredFileDTO upload(String namespace, InputStream content, long size, String originalFilename, String contentType) {
        validateNamespace(namespace);
        Assert.notNull(content, "上传内容不能为空");
        Assert.isTrue(size >= 0, "上传内容大小不能小于 0");
        String detected = resolveContentType(originalFilename, contentType);
        String key = documentKey(namespace, originalFilename);
        objectStorageClient.streamPut(kbBucket, key, content, size, detected);
        return buildStoredFileDTO(key, originalFilename, detected, size);
    }

    @Override
    @SneakyThrows
    public StoredFileDTO upload(String namespace, byte[] content, String originalFilename, String contentType) {
        validateNamespace(namespace);
        Assert.notNull(content, "上传内容不能为空");
        String detected = resolveContentType(originalFilename, contentType);
        String key = documentKey(namespace, originalFilename);
        // byte[] 本身已在内存中，ByteArrayInputStream 不产生额外拷贝
        objectStorageClient.streamPut(kbBucket, key, new ByteArrayInputStream(content), content.length, detected);
        return buildStoredFileDTO(key, originalFilename, detected, content.length);
    }

    @Override
    @SneakyThrows
    public StoredFileDTO reliableUpload(String namespace, InputStream content, long size, String originalFilename, String contentType) {
        validateNamespace(namespace);
        Assert.notNull(content, "上传内容不能为空");
        Assert.isTrue(size >= 0, "上传内容大小不能小于 0");
        String detected = resolveContentType(originalFilename, contentType);
        String key = documentKey(namespace, originalFilename);
        objectStorageClient.reliablePut(kbBucket, key, content, size, detected);
        return buildStoredFileDTO(key, originalFilename, detected, size);
    }

    @Override
    @SneakyThrows
    public StoredFileDTO uploadAsset(byte[] content, String originalFilename, String contentType) {
        Assert.notNull(content, "上传内容不能为空");
        String detected = resolveContentType(originalFilename, contentType);
        String key = randomKey(originalFilename);
        objectStorageClient.streamPut(assetBucket, key, new ByteArrayInputStream(content), content.length, detected);
        return buildStoredFileDTO(key, originalFilename, detected, content.length);
    }

    @Override
    public InputStream openStream(String key) {
        Assert.notBlank(key, "对象 key 不能为空");
        return objectStorageClient.getObject(kbBucket, key);
    }

    @Override
    public void deleteByUrl(String key) {
        Assert.notBlank(key, "对象 key 不能为空");
        objectStorageClient.deleteObject(kbBucket, key);
    }

    @Override
    public String getPublicUrl(String key) {
        Assert.notBlank(key, "对象 key 不能为空");
        return objectStorageClient.buildPublicUrl(assetBucket, key);
    }

    @Override
    public void createKnowledgeSpace(String namespace) {
        validateNamespace(namespace);
        String markerKey = namespace + "/";
        if (objectStorageClient.objectExists(kbBucket, markerKey)) {
            return;
        }

        // 集群下用分布式锁 + 双重检查保证目录只建一次，替代旧 createBucket 的冲突保证
        RLock lock = redissonClient.getLock(LOCK_KEY_PREFIX + namespace);
        boolean locked;
        try {
            locked = lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("知识库目录初始化获取分布式锁被中断 namespace=" + namespace);
        }
        if (!locked) {
            throw new ServiceException("知识库目录初始化获取分布式锁超时 namespace=" + namespace);
        }

        try {
            if (objectStorageClient.objectExists(kbBucket, markerKey)) {
                return;
            }
            // 写一个 0 字节标记对象，使空知识库目录在控制台可见
            objectStorageClient.streamPut(kbBucket, markerKey, new ByteArrayInputStream(new byte[0]), 0, null);
            log.info("知识库目录创建成功 bucket={}, namespace={}", kbBucket, namespace);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    @Override
    public void deleteKnowledgeSpace(String namespace) {
        validateNamespace(namespace);
        objectStorageClient.deleteByPrefix(kbBucket, namespace + "/");
    }

    /**
     * 组装知识库文档 key：{@code {namespace}/{uuid}.{ext}}
     */
    private String documentKey(String namespace, String originalFilename) {
        return namespace + "/" + randomKey(originalFilename);
    }

    private String extractSuffix(String filename) {
        if (filename == null) {
            return "";
        }
        int idx = filename.lastIndexOf('.');
        return (idx < 0 || idx == filename.length() - 1) ? "" : filename.substring(idx + 1).trim();
    }

    /**
     * 生成随机对象 key：{@code {32位十六进制}.{ext}}，即去掉连字符的 UUID 加原始后缀
     */
    private String randomKey(String originalFilename) {
        String suffix = extractSuffix(originalFilename);
        String key = UUID.randomUUID().toString().replace("-", "");
        return suffix.isBlank() ? key : key + "." + suffix;
    }

    private void validateNamespace(String namespace) {
        Assert.notBlank(namespace, "namespace 不能为空");
    }

    private StoredFileDTO buildStoredFileDTO(String url, String originalFilename,
                                             String contentType, long size) {
        // 展示标签唯一产生点：扩展名优先，取值集合封闭
        String detectedType = DisplayType.of(originalFilename, contentType).getCode();
        return StoredFileDTO.builder()
                .url(url)
                .detectedType(detectedType)
                .mimeType(contentType)
                .size(size)
                .originalFilename(originalFilename)
                .build();
    }

    private String resolveContentType(String originalFilename, String contentType) {
        if (contentType != null && !contentType.isBlank()) {
            return contentType;
        }
        if (originalFilename != null && !originalFilename.isBlank()) {
            return TIKA.detect(originalFilename);
        }
        return null;
    }
}`

## 13. 文件 9：删除 rag/service/impl/LoggingFileStorageService.java
必须删除 ，否则容器里会有两个`FileStorageService` Bean，`KnowledgeBaseServiceImpl` /`KnowledgeDocumentServiceImpl` /`KnowledgeBaseCleanupConsumer` 注入时抛`NoUniqueBeanDefinitionException` 。

## 14. 调用方影响核对（本步无需改动代码）
调用方 变化 KnowledgeBaseServiceImpl`createKnowledgeSpace` 签名不变，由"日志占位"升级为真实建目录（写标记对象，Redisson 锁幂等） KnowledgeBaseCleanupConsumer`deleteKnowledgeSpace` 签名不变，升级为真实按前缀清空目录 KnowledgeDocumentServiceImpl.upload`upload(collectionName, file)` 真实落盘；`fileUrl` 落的是 裸 key （`{collectionName}/{32hex}.{ext}` ），不再是`stub://` KnowledgeDocumentServiceImpl.deleteStoredFileQuietly`deleteByUrl(fileUrl)` 由桩升级为真实删除（best-effort try-catch 语义不变） `StoredFileDTO` 结构不变（`url/detectedType/mimeType/size/originalFilename` ）

## 15. 诚实标注（未就绪 / 边界）
1. OSS 分支未实现 ：`OssObjectStorageClient` +`OSS` Bean +`type=oss` 均未做（testrag 无`aliyun-sdk-oss` ）。当前`application.yml` 为`type: s3` ，不影响运行。
2. Tika 解析未接 ：本步只用`tika-core` 做`detect` 类型探测；PDF/DOCX/Markdown 的 内容抽取 需`tika-parsers-standard-package` ，留到阶段6。
3. URL 来源上传仍桩 ：`KnowledgeDocumentServiceImpl.resolveStoredFile` 的 URL 分支仍抛"远程拉取模块未就绪"，本步不涉及`remoteFileFetcher` 。
4. 预览(16)/源文件(17)未接 ：`openStream` /`getPublicUrl` 已实现，但对应接口（`/preview` 、`/file` ）尚未落地，属下一步。
5. `uploadAsset` /`reliableUpload` 暂无调用方 ：为多模态资产与后续分块链路预留，已实现但当前无业务入口。
6. 旧桶`ragent-sources` /`ragent-assets` 保留 ：属 ragent 蓝本项目资产，testrag 不读写、可忽略。
7. PIPELINE / 数据通道 、 `IngestionSpecSchemaProvider` 的`profileExtensions` 硬编码 等仍为既有后置项，与本次无关。