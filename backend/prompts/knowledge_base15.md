# 复刻提示词：文档预览（功能16）+ 源文件下载（功能17）
## 0. 任务目标
为页面2 补两个只读端点，一比一复刻 ragent 的`KnowledgeDocumentController.preview / file` ：

- 功能16 预览 ：`GET /knowledge-base/docs/{docId}/preview` → 返回 markdown 原文 （`Result<String>` ），前端渲染
- 功能17 源文件 ：`GET /knowledge-base/docs/{docId}/file` → 直接向`HttpServletResponse` 流式写出源文件（PDF/图片等浏览器原生渲染）
均为 纯读 、无副作用、无事务、无 DB 变更、无`@LogRecord` 。

## 0.1 前置依赖（已就绪，无需再做）
依赖 状态 `FileStorageService.openStream(String key)` ✅ 已存在（页面14 已落地） `DisplayType` （`org.example.testrag.rag.util.DisplayType` ） ✅ 已存在 `KnowledgeDocumentVO.getFileType()/getDocName()/getFileUrl()` ✅ 已存在 `KnowledgeDocumentServiceImpl.documentMapper` ✅ 已存在

## 1. 涉及文件（3 处修改，无新增/删除）
# 文件 动作 1 `knowledge/service/KnowledgeDocumentService.java` 接口加`preview` 2 `knowledge/service/impl/KnowledgeDocumentServiceImpl.java` 实现`preview` + 3 个 import 3 `knowledge/controller/KnowledgeDocumentController.java` 加`preview` /`file` 端点 +`CONTENT_TYPE_MAP` + 注入`FileStorageService`

## 2. 文件 1：KnowledgeDocumentService.java（加接口方法）
在`KnowledgeDocumentVO get(String docId);` 之后追加：

Java

1
2
3
4
5
6
7

`    /**
     * 预览 markdown 文档内容（仅支持展示类型为 markdown 的文档，其余返回 400 语义异常）
     *
     * @param docId 文档 ID
     * @return markdown 原文，前端负责渲染
     */
    String preview(String docId);`

## 3. 文件 2：KnowledgeDocumentServiceImpl.java
新增 import （追加到现有 import 区）：

Java

1
2
3
4

`import org.example.testrag.rag.util.DisplayType;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;`

新增方法 （建议放在`get` 方法之后，与 ragent 位置一致）：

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

`    @Override
    public String preview(String docId) {
        KnowledgeDocumentDO documentDO = documentMapper.selectById(docId);
        if (documentDO == null) {
            throw new ClientException("文档不存在");
        }
        // 展示类型判定：仅 markdown 走文本预览，其余（PDF/图片等）由源文件端点直出
        if (DisplayType.from(documentDO.getFileType()) != DisplayType.MARKDOWN) {
            throw new ClientException("仅支持预览 markdown 格式文档");
        }
        try (InputStream in = fileStorageService.openStream(documentDO.getFileUrl())) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (ClientException e) {
            throw e;
        } catch (Exception e) {
            throw new ClientException("读取文档内容失败: " + e.getMessage());
        }
    }`
 说明：入口通过`selectById` 直接拿 DO（用`fileUrl` 读流），不走`get(docId)` 的 VO 路径——与 ragent 一致；逻辑删除文档`selectById` 自动过滤，返回 null 即"文档不存在"。
## 4. 文件 3：KnowledgeDocumentController.java
新增 import （追加）：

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

`import org.example.testrag.knowledge.controller.vo.KnowledgeDocumentVO;
import org.example.testrag.rag.service.FileStorageService;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;`
 注：`KnowledgeDocumentVO` 若已 import 则跳过；`FileStorageService` 是本次新增字段。
新增依赖字段 （放在`ingestionSpecSchemaProvider` 之后）：

Java

1

`    private final FileStorageService fileStorageService;`

新增常量 （放在类字段区，`documentService` 字段之前后皆可）：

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

`    /**
     * 展示类型 → Content-Type：源文件端点用浏览器内联渲染
     * <p>key 取自 {@code fileType}（= DisplayType.code），未知类型回落 octet-stream
     */
    private static final Map<String, String> CONTENT_TYPE_MAP = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("markdown", "text/markdown"),
            Map.entry("md", "text/markdown"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv;charset=utf-8"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("svg", "image/svg+xml")
    );`

新增两个端点 （追加到类末尾）：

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

`    /**
     * 预览 markdown 文档内容
     */
    @GetMapping("/knowledge-base/docs/{docId}/preview")
    public Result<String> preview(@PathVariable String docId) {
        return Results.success(documentService.preview(docId));
    }

    /**
     * 获取文档源文件（PDF / 图片等浏览器原生支持的格式直接内联渲染）
     * <p>直接流式写入响应体，绕过统一 Result 包装（返回 void）
     */
    @GetMapping("/knowledge-base/docs/{docId}/file")
    public void file(@PathVariable String docId, HttpServletResponse response) throws Exception {
        KnowledgeDocumentVO doc = documentService.get(docId);
        String fileType = doc.getFileType() != null ? doc.getFileType().toLowerCase() : "";
        String contentType = CONTENT_TYPE_MAP.getOrDefault(fileType, "application/octet-stream");
        response.setContentType(contentType);
        response.setHeader("Content-Disposition",
                "inline; filename=\"" + URLEncoder.encode(doc.getDocName(), StandardCharsets.UTF_8) + "\"");
        try (InputStream in = fileStorageService.openStream(doc.getFileUrl())) {
            StreamUtils.copy(in, response.getOutputStream());
        }
    }`

## 5. 诚实标注（未就绪 / 边界）
1. 预览仅支持 markdown ：靠`DisplayType.from(fileType) == MARKDOWN` 判定，其余抛"仅支持预览 markdown 格式文档"（`ClientException` ）；PDF/图片等走`/file` 端点直出。此为 ragent 一比一行为，非裁剪。
2. 服务端不渲染 markdown ：返回原文（UTF-8 字符串）由前端渲染。此前页面2 计划表写的 "commonmark" 实际未被 ragent 使用 ——为保一比一，本步不引 commonmark，也不做服务端渲染。
3. `/file` "inline" 语义 ：`Content-Disposition: inline` + 扩展名 → Content-Type，能浏览器内联渲染的格式（PDF/图片）直接预览，其余类型浏览器会自行回落下载。
4. Content-Type 覆盖范围有限 ：仅覆盖`CONTENT_TYPE_MAP` 列出的类型，未命中回落`application/octet-stream` （与 ragent 一致，非缺陷）。
5. 无鉴权处理 ：沿用 testrag 现状（对照 ragent 亦无显式鉴权/放行逻辑）；若后续接入 Sa-Token 拦截器，需补`/file` 、`/preview` 的放行或鉴权，本步不涉及。
6. errors（响应头/流中断） ：`/file` 在流写出中途异常无法回退为 JSON 错误（响应头已提交），与 ragent 行为一致。
## 6. 验收自测
1. 上传一个`规范.md` → 文档`fileType=markdown` ：
   - `GET /knowledge-base/docs/{docId}/preview` → 返回 markdown 原文（`code=200` ，`data` 为文本）
2. 上传`说明.pdf` （`fileType=pdf` ）：
   - `GET .../preview` → 返回"仅支持预览 markdown 格式文档"业务异常
   - `GET .../file` → 响应头`Content-Type: application/pdf` 、`Content-Disposition: inline; filename="..."` ，正文为 PDF 字节流（浏览器可直接预览）
3. 传图片`x.png` →`/file` 返回`image/png` 且能内联显示。
4. 传入已删除 docId →`/preview` 、`/file` 均返回"文档不存在"。
5. 传入系统中不存在的 docId → 同上。