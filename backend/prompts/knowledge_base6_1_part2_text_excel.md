# 阶段 6.1 — Part 2：本地文本解析器 + Excel POI 解析器（完整源码）

> 前置：`prompts/knowledge_base6_1_spec.md` 的 6.1a 框架骨架已落地（Block 模型 / DocumentParser /
> ParserType / ParseProfile（沿用现有 `knowledge.ingestion.ParseProfile`，**D1=A 不迁移**）/ ParserRegistry / MimeTypeDetector /
> TextCleanupUtil / BlockTextRenderer）。
>
> 本文件 = **6.1b（Tika / Markdown / CSV）+ 6.1c（Excel POI 4 文件）** 的逐行源码，可直接复制。
> 全部按 testrag 包名（`org.example.testrag.*`）、异常复用 `common.convention.exception.*`、已删 License 头。
>
> 依赖（pom 变更见 spec §6）：`tika-parsers-standard-package`（Tika 全解析器）、`poi-ooxml`；
> `commonmark` + `commonmark-ext-gfm-tables` 已具备。

---

## 6.1b-1 `core/parser/TikaDocumentParser.java`

```java
package org.example.testrag.core.parser;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Apache Tika 解析器：纯文本类格式的兜底，覆盖 HTML / JSON / XML / RTF 及未被更专门的解析器认领的
 * {@code text/*}；复杂版面（PDF / Word / PPT）走 MinerU，表格走 POI / CSV，markdown 走 commonmark
 * <p>
 * 长尾靠 {@code text/*} 通配键覆盖，精确键一律优先于通配键，因此 {@code text/csv}、
 * {@code text/plain}、{@code text/x-web-markdown}（Tika 探测 {@code .md} 的产出）都不会落到这里
 */
@Slf4j
@Component
public class TikaDocumentParser implements DocumentParser {

    private static final Tika TIKA = new Tika();

    static {
        PDFParserConfig pdfConfig = new PDFParserConfig();
        pdfConfig.setExtractInlineImages(false);
        pdfConfig.setExtractUniqueInlineImagesOnly(true);
    }

    @Override
    public String getParserType() {
        return ParserType.TIKA.getType();
    }

    /**
     * 结构化解析：Tika 输出是平文本，无章节标题 / 表格结构可挖，故按 {@code \n\n+} 空行分段，只产 ParagraphBlock
     */
    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            return ParsedDocument.of(List.of());
        }

        String text;
        try (ByteArrayInputStream is = new ByteArrayInputStream(content)) {
            text = TIKA.parseToString(is);
            text = TextCleanupUtil.cleanup(text);
        } catch (Exception e) {
            log.error("Tika 结构化解析失败，MIME 类型: {}", mimeType, e);
            throw new ServiceException("文档解析失败: " + e.getMessage());
        }

        Provenance prov = Provenance.ofFile(extractSourceFile(options));
        List<Block> blocks = new ArrayList<>();
        for (String segment : text.split("\\n{2,}")) {
            String trimmed = segment.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            blocks.add(new ParagraphBlock(prov, trimmed));
        }
        return ParsedDocument.of(blocks, Map.of("parser", getParserType(), "mimeType", mimeType == null ? "" : mimeType));
    }

    private String extractSourceFile(Map<String, Object> options) {
        if (options == null) {
            return "";
        }
        Object v = options.get("sourceFile");
        return v == null ? "" : v.toString();
    }

    /**
     * 精确键覆盖已声明支持的格式，{@code text/*} 通配只兜未声明的长尾；刻意不认领 image 与未知 MIME，
     * 认不出来就报错，不要兜底产出垃圾文本
     */
    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(ParseProfile.FAST, Set.of(
                "text/*",
                "text/html",
                "application/json",
                "application/xml",
                "application/xhtml+xml",
                "application/rtf"
        ));
    }
}
```

---

## 6.1b-2 `core/parser/MarkdownDocumentParser.java`

```java
package org.example.testrag.core.parser;

import org.example.testrag.core.parser.model.AssetRef;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.CodeBlock;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.example.testrag.core.parser.model.HtmlTableBlock;
import org.example.testrag.core.parser.model.ImageBlock;
import org.example.testrag.core.parser.model.ListBlock;
import org.example.testrag.core.parser.model.ParagraphBlock;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableBody;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Document;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Markdown 文档解析器：用 commonmark-java 解析 AST，按标题、段落、代码块、列表、GFM 表格与内嵌 HTML 产出对应 Block
 */
@Component
public class MarkdownDocumentParser implements DocumentParser {

    /**
     * commonmark 解析器，线程安全可共享
     */
    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .build();

    @Override
    public String getParserType() {
        return ParserType.MARKDOWN.getType();
    }

    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            return ParsedDocument.of(List.of());
        }

        String text = new String(content, StandardCharsets.UTF_8);
        Provenance prov = Provenance.ofFile(extractSourceFile(options));

        Document doc = (Document) PARSER.parse(text);
        BlockExtractingVisitor visitor = new BlockExtractingVisitor(prov);
        doc.accept(visitor);

        return ParsedDocument.of(visitor.getBlocks(), Map.of(
                "parser", getParserType(),
                "mimeType", mimeType == null ? "" : mimeType,
                "blocks", visitor.getBlocks().size()
        ));
    }

    /**
     * MIME 有两个来源，认领清单要同时覆盖：{@code text/x-web-markdown} 是 Tika 探测 {@code .md} 的产出，
     * {@code text/markdown}（RFC 7763）与 {@code text/x-markdown} 则来自外部 Content-Type，Tika 从不产出，
     * 看着像重复项但删不得
     * <p>
     * 认领 {@code text/plain} 同样刻意：txt 的缩进段落与列表交给本解析器至少能拿到结构
     */
    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(ParseProfile.FAST, Set.of(
                "text/x-web-markdown",
                "text/markdown",
                "text/x-markdown",
                "text/plain"
        ));
    }

    private static String extractSourceFile(Map<String, Object> options) {
        if (options == null) {
            return "";
        }
        Object v = options.get("sourceFile");
        return v == null ? "" : v.toString();
    }

    // ===================== AST Visitor =====================

    /**
     * AST 访问器：commonmark 节点 → testrag Block，只处理顶层 block，不递归进嵌套
     * （列表项内的代码块仍归 ListBlock）
     */
    private static final class BlockExtractingVisitor extends AbstractVisitor {

        private final Provenance provenance;
        private final List<Block> blocks = new ArrayList<>();

        BlockExtractingVisitor(Provenance provenance) {
            this.provenance = provenance;
        }

        List<Block> getBlocks() {
            return blocks;
        }

        @Override
        public void visit(Heading heading) {
            blocks.add(new HeadingBlock(
                    provenance,
                    heading.getLevel(),
                    extractInlineText(heading)
            ));
            // 不向下递归，标题内的 inline 已合并
        }

        @Override
        public void visit(Paragraph paragraph) {
            // 只处理顶层段落，列表项内的段落归 ListBlock
            if (paragraph.getParent() instanceof ListItem) {
                return;
            }
            // 独占一行的图片按图片块产出，而不是压成一段只剩 alt 文本的文字
            Image standaloneImage = asStandaloneImage(paragraph);
            if (standaloneImage != null) {
                blocks.add(toImageBlock(standaloneImage, provenance));
                return;
            }
            String text = extractInlineText(paragraph);
            if (!text.isEmpty()) {
                blocks.add(new ParagraphBlock(provenance, text));
            }
        }

        /**
         * 内嵌 HTML：{@code HtmlBlock} 是叶子节点、内容只在 literal 里，不接管就被基类的 visitChildren 静默丢弃
         * <p>
         * 表格另立块类型，落成段落会被按字符硬切、断面停在标签中间
         */
        @Override
        public void visit(HtmlBlock htmlBlock) {
            String html = htmlBlock.getLiteral() == null ? "" : htmlBlock.getLiteral().strip();
            if (html.isEmpty()) {
                return;
            }
            blocks.add(html.regionMatches(true, 0, "<table", 0, 6)
                    ? new HtmlTableBlock(provenance, html)
                    : new ParagraphBlock(provenance, html));
        }

        @Override
        public void visit(FencedCodeBlock codeBlock) {
            blocks.add(new CodeBlock(
                    provenance,
                    codeBlock.getInfo(),
                    stripTrailingNewline(codeBlock.getLiteral())
            ));
        }

        @Override
        public void visit(IndentedCodeBlock codeBlock) {
            blocks.add(new CodeBlock(
                    provenance,
                    null,
                    stripTrailingNewline(codeBlock.getLiteral())
            ));
        }

        @Override
        public void visit(BulletList bulletList) {
            blocks.add(buildListBlock(bulletList, false));
            // 不向下递归
        }

        @Override
        public void visit(OrderedList orderedList) {
            blocks.add(buildListBlock(orderedList, true));
            // 不向下递归
        }

        @Override
        public void visit(org.commonmark.node.CustomBlock customBlock) {
            // GFM TableBlock 是 CustomBlock 子类
            if (customBlock instanceof TableBlock tableBlock) {
                handleTable(tableBlock);
                return;
            }
            super.visit(customBlock);
        }

        private ListBlock buildListBlock(Node listNode, boolean ordered) {
            List<String> items = new ArrayList<>();
            Node child = listNode.getFirstChild();
            while (child != null) {
                if (child instanceof ListItem) {
                    items.add(extractInlineText(child).trim());
                }
                child = child.getNext();
            }
            return new ListBlock(provenance, ordered, items);
        }

        private void handleTable(TableBlock tableBlock) {
            List<String> headers = new ArrayList<>();
            List<List<String>> rows = new ArrayList<>();

            Node child = tableBlock.getFirstChild();
            while (child != null) {
                if (child instanceof TableHead head) {
                    Node hr = head.getFirstChild();
                    if (hr instanceof TableRow tr) {
                        headers.addAll(extractCellTexts(tr));
                    }
                } else if (child instanceof TableBody body) {
                    Node tr = body.getFirstChild();
                    while (tr != null) {
                        if (tr instanceof TableRow row) {
                            rows.add(extractCellTexts(row));
                        }
                        tr = tr.getNext();
                    }
                }
                child = child.getNext();
            }

            blocks.add(new org.example.testrag.core.parser.model.TableBlock(
                    provenance,
                    headers,
                    rows
            ));
        }

        private List<String> extractCellTexts(TableRow row) {
            List<String> cells = new ArrayList<>();
            Node cell = row.getFirstChild();
            while (cell != null) {
                if (cell instanceof TableCell tc) {
                    cells.add(extractInlineText(tc).trim());
                }
                cell = cell.getNext();
            }
            return cells;
        }
    }

    /**
     * 拼接节点内所有 inline 文本（Text / Code / Link / Emphasis 等），
     * Link 保留 {@code [text](url)} 形式以与下游 ImageChunker 风格一致
     */
    private static String extractInlineText(Node parent) {
        StringBuilder sb = new StringBuilder();
        Node child = parent.getFirstChild();
        while (child != null) {
            appendInline(sb, child);
            child = child.getNext();
        }
        return sb.toString();
    }

    private static void appendInline(StringBuilder sb, Node node) {
        if (node instanceof Text t) {
            sb.append(t.getLiteral());
        } else if (node instanceof Code code) {
            sb.append('`').append(code.getLiteral()).append('`');
        } else if (node instanceof Link link) {
            String inner = extractInlineText(link);
            String dest = link.getDestination();
            sb.append('[').append(inner).append("](").append(dest).append(')');
        } else if (node instanceof Image image) {
            // 必须带上 URL：只剩 alt 文本的话，md 里的图在知识库中既不可引用也不可预览
            sb.append("![").append(extractInlineText(image)).append("](")
                    .append(image.getDestination() == null ? "" : image.getDestination()).append(')');
        } else if (node instanceof Emphasis || node instanceof StrongEmphasis) {
            // 保留 inline 文本，丢掉 markdown 强调标记
            sb.append(extractInlineText(node));
        } else if (node instanceof SoftLineBreak || node instanceof HardLineBreak) {
            sb.append('\n');
        } else if (node.getFirstChild() != null) {
            Node child = node.getFirstChild();
            while (child != null) {
                appendInline(sb, child);
                child = child.getNext();
            }
        }
    }

    /**
     * 段落是否只包含一张图片（允许周围有空白文本）
     */
    private static Image asStandaloneImage(Paragraph paragraph) {
        Image found = null;
        Node child = paragraph.getFirstChild();
        while (child != null) {
            if (child instanceof Image image) {
                if (found != null) {
                    return null;
                }
                found = image;
            } else if (!(child instanceof SoftLineBreak || child instanceof HardLineBreak)
                    && !(child instanceof Text text && text.getLiteral().isBlank())) {
                return null;
            }
            child = child.getNext();
        }
        return found;
    }

    /**
     * 图片节点 → 图片块
     * <p>
     * 地址是作者写的原样地址（外链或相对路径），不经过资产上传，因此没有图生文描述，
     * 向量文本由分块阶段回落到链接本身
     */
    private static ImageBlock toImageBlock(Image image, Provenance provenance) {
        String url = image.getDestination() == null ? "" : image.getDestination();
        String altText = extractInlineText(image);
        return new ImageBlock(
                provenance,
                new AssetRef(url, guessImageMime(url)),
                image.getTitle(),
                altText
        );
    }

    /**
     * 按地址后缀猜 MIME：图片地址不经过字节探测，只能按扩展名给一个合理值
     */
    private static String guessImageMime(String url) {
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return null;
    }

    private static String stripTrailingNewline(String s) {
        if (s == null) {
            return "";
        }
        if (s.endsWith("\n")) {
            return s.substring(0, s.length() - 1);
        }
        return s;
    }
}
```

---

## 6.1b-3 `core/parser/CsvDocumentParser.java`

```java
package org.example.testrag.core.parser;

import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.core.parser.model.TableBlock;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.detect.AutoDetectReader;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * CSV 文档解析器：把 CSV 当作一张规整的 key-val 表，首行表头、其余数据行，产出单个 {@link TableBlock}，
 * 下游与 Excel 共用 TableChunker 做行级切分 + key-value 嵌入
 * <p>
 * 认领精确 MIME 以优先于 Tika 的 {@code text/*} 通配，避免 CSV 被当平文本切碎
 */
@Slf4j
@Component
public class CsvDocumentParser implements DocumentParser {

    public static final String OPT_SOURCE_FILE = "sourceFile";

    private static final char BOM = '\uFEFF';

    @Override
    public String getParserType() {
        return ParserType.CSV.getType();
    }

    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(ParseProfile.FAST, Set.of(
                "text/csv",
                "application/csv",
                "text/comma-separated-values"
        ));
    }

    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            return ParsedDocument.of(List.of());
        }

        String text = decode(content);
        List<List<String>> grid = parseCsv(text);
        grid.removeIf(CsvDocumentParser::isBlankRow);
        if (grid.isEmpty()) {
            return ParsedDocument.of(List.of());
        }

        List<String> headers = grid.get(0);
        int width = headers.size();
        List<List<String>> rows = new ArrayList<>(grid.size() - 1);
        for (int i = 1; i < grid.size(); i++) {
            rows.add(padRow(grid.get(i), width));
        }

        Provenance prov = Provenance.ofFile(extractSourceFile(options));
        TableBlock block = new TableBlock(prov, headers, rows);
        return ParsedDocument.of(List.of(block), Map.of(
                "parser", getParserType(),
                "mimeType", mimeType == null ? "" : mimeType,
                "rows", rows.size(),
                "columns", width
        ));
    }

    /**
     * 用 Tika {@link AutoDetectReader} 探测字符集解码（兼容 UTF-8 / GBK / UTF-16 等），
     * 失败回退 UTF-8；统一剥离开头 BOM
     */
    private String decode(byte[] content) {
        try (Reader reader = new AutoDetectReader(new ByteArrayInputStream(content))) {
            StringBuilder sb = new StringBuilder(content.length);
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            return stripBom(sb.toString());
        } catch (Exception e) {
            log.warn("CSV 字符集探测失败，回退 UTF-8", e);
            return stripBom(new String(content, StandardCharsets.UTF_8));
        }
    }

    private static String stripBom(String text) {
        return !text.isEmpty() && text.charAt(0) == BOM ? text.substring(1) : text;
    }

    /**
     * RFC4180 解析：引号内的逗号 / 换行视作普通字符，{@code ""} 解析为字面量引号
     */
    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> current = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int i = 0;
        int len = text.length();
        while (i < len) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < len && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                field.append(c);
                i++;
                continue;
            }
            if (c == '"') {
                inQuotes = true;
                i++;
            } else if (c == ',') {
                current.add(field.toString());
                field.setLength(0);
                i++;
            } else if (c == '\r' || c == '\n') {
                current.add(field.toString());
                field.setLength(0);
                rows.add(current);
                current = new ArrayList<>();
                // 吞掉 CRLF 的第二个字符
                i += (c == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') ? 2 : 1;
            } else {
                field.append(c);
                i++;
            }
        }
        // 末尾未以换行结束的残留记录
        if (!field.isEmpty() || !current.isEmpty()) {
            current.add(field.toString());
            rows.add(current);
        }
        return rows;
    }

    /**
     * 数据行短于表头时右侧补空串对齐（超出则原样保留）
     */
    private static List<String> padRow(List<String> row, int width) {
        if (row.size() >= width) {
            return row;
        }
        List<String> padded = new ArrayList<>(width);
        padded.addAll(row);
        while (padded.size() < width) {
            padded.add("");
        }
        return padded;
    }

    private static boolean isBlankRow(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private String extractSourceFile(Map<String, Object> options) {
        if (options == null) {
            return "";
        }
        Object v = options.get(OPT_SOURCE_FILE);
        return v == null ? "" : v.toString();
    }
}
```

---

## 6.1c-1 `core/parser/excel/ExcelValueFormatter.java`

```java
package org.example.testrag.core.parser.excel;

import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Workbook;

/**
 * Excel cell 值格式化工具
 * <p>
 * 处理优先级：
 * <ol>
 *   <li>空 cell → 空字符串</li>
 *   <li>公式 cell：用 evaluator 求值 → 失败回退到缓存值 → 再失败回退到原始公式字符串</li>
 *   <li>其他 cell：DataFormatter 直接格式化（覆盖数值、日期、布尔）</li>
 * </ol>
 */
@Slf4j
public final class ExcelValueFormatter {

    private ExcelValueFormatter() {
    }

    /**
     * 格式化 cell 为字符串
     *
     * @param cell      cell 实例，可空（返回空字符串）
     * @param formatter DataFormatter 实例（线程不安全，调用方持有）
     * @param evaluator 公式求值器，可空（无 evaluator 时公式 cell 走缓存值或公式字符串）
     * @return 格式化后的字符串（已 trim）
     */
    public static String format(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) {
            return "";
        }

        if (cell.getCellType() == CellType.FORMULA) {
            return formatFormulaCell(cell, formatter, evaluator);
        }

        return formatter.formatCellValue(cell).trim();
    }

    private static String formatFormulaCell(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        // 第 1 选择：通过 evaluator 求值
        if (evaluator != null) {
            try {
                return formatter.formatCellValue(cell, evaluator).trim();
            } catch (Exception e) {
                log.warn("公式 cell evaluate 失败，回退到缓存值。cell: {}", describe(cell), e);
            }
        }

        // 第 2 选择：直接读 cached formula result（POI 5.x 默认会缓存上次写入时的结果）
        try {
            CellType cachedType = cell.getCachedFormulaResultType();
            return switch (cachedType) {
                case NUMERIC -> formatter.formatCellValue(cell).trim();
                case STRING -> cell.getStringCellValue().trim();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                case ERROR -> "";
                default -> cell.getCellFormula();
            };
        } catch (Exception e) {
            log.warn("读取公式缓存值失败，回退到公式字符串。cell: {}", describe(cell), e);
        }

        // 第 3 选择：原始公式字符串
        try {
            return cell.getCellFormula();
        } catch (Exception e) {
            log.warn("读取公式字符串失败，返回空。cell: {}", describe(cell), e);
            return "";
        }
    }

    /**
     * 判断 cell 是否被划删除线（字体级 strikeout）
     * <p>
     * 业务里"删除线 = 软删除"约定，整行划线即整行 cell 字体 strikeout；按 cell 字体判定，
     * XSSF / HSSF 通用。富文本局部划线（同 cell 内仅部分文字划线）不在此判定范围，按需再扩展
     *
     * @return cell 字体带 strikeout 返回 true；空 cell / 无样式 / 异常一律 false
     */
    public static boolean isStrikethrough(Cell cell) {
        if (cell == null) {
            return false;
        }
        try {
            CellStyle style = cell.getCellStyle();
            if (style == null) {
                return false;
            }
            Workbook workbook = cell.getSheet().getWorkbook();
            Font font = workbook.getFontAt(style.getFontIndex());
            return font != null && font.getStrikeout();
        } catch (Exception e) {
            return false;
        }
    }

    private static String describe(Cell cell) {
        return cell.getSheet().getSheetName()
                + "!" + cell.getAddress().formatAsString();
    }
}
```

---

## 6.1c-2 `core/parser/excel/ExcelHyperlinkResolver.java`

```java
package org.example.testrag.core.parser.excel;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Hyperlink;

/**
 * Excel 超链接解析器
 * <p>
 * 解决"文字里放链接"的硬需求：cell 的可见文字与底层 URL 是分离的（URL 是 cell metadata），
 * 必须显式读出 hyperlink 并拼接成 markdown 内联形式 {@code [text](url)}
 * <p>
 * MinerU 等 OCR / 版面识别工具无法拿到此元数据 —— 这是 Excel 必须走 POI 的核心原因
 */
public final class ExcelHyperlinkResolver {

    private ExcelHyperlinkResolver() {
    }

    /**
     * 包装 cell 文字为 markdown 内联超链接形式
     *
     * @param cellText cell 的可见文字（已经过 ExcelValueFormatter 格式化）
     * @param cell     cell 实例，用于查询 hyperlink；可空
     * @return 如果 cell 有非空超链接：{@code [cellText](url)};否则原样返回 cellText
     */
    public static String wrap(String cellText, Cell cell) {
        if (cell == null) {
            return cellText == null ? "" : cellText;
        }
        Hyperlink hyperlink = cell.getHyperlink();
        if (hyperlink == null) {
            return cellText == null ? "" : cellText;
        }
        String url = hyperlink.getAddress();
        if (url == null || url.isBlank()) {
            return cellText == null ? "" : cellText;
        }
        String visible = (cellText == null || cellText.isEmpty()) ? hyperlink.getLabel() : cellText;
        if (visible == null || visible.isEmpty()) {
            visible = url;
        }
        return "[" + visible + "](" + url + ")";
    }
}
```

---

## 6.1c-3 `core/parser/excel/ExcelTableNormalizer.java`

```java
package org.example.testrag.core.parser.excel;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;

import java.util.ArrayList;
import java.util.List;

/**
 * Excel 表格规范化器（简单 key-val 版）
 * <p>
 * 把一个 POI Sheet 转为单个干净的 (headers, rows) 二维结构，只处理「规整单表」的通用清洗：
 * <ul>
 *   <li>合并单元格展开：合并区域的左上角值复制到该区域每个 cell（行级 chunk 自包含友好）</li>
 *   <li>多行表头展平：前 N 行合并成单行表头，列名用分隔符拼接（如 "财务|收入"）</li>
 *   <li>超链接保留：cell 文字外包 {@code [text](url)}</li>
 *   <li>公式回退：通过 {@link ExcelValueFormatter}</li>
 *   <li>全空行 / 尾部全空列跳过</li>
 * </ul>
 * <p>
 * <b>不再做</b>多表格区域切分、文档/section 标题识别、横向重复列折叠等版面启发式
 * 这类复杂版面的 Excel 应由上层路由到 MinerU 解析，POI 只负责一 sheet 一张规整表
 */
public final class ExcelTableNormalizer {

    /**
     * 多行表头展平时使用的分隔符
     */
    public static final String HEADER_SEPARATOR = "|";

    /**
     * 划删除线 cell 的包裹标记（软删除约定：用 GFM 删除线 {@code ~~值~~} 包裹原值，保留文本并显式标注）
     */
    private static final String STRIKETHROUGH_WRAP = "~~";

    private ExcelTableNormalizer() {
    }

    /**
     * 规范化结果
     *
     * @param headers 已展平的列名（长度等于有效列数）
     * @param rows    数据行（与 headers 对齐，全空行已跳过）
     */
    public record NormalizedTable(
            List<String> headers,
            List<List<String>> rows
    ) {
        public boolean isEmpty() {
            return headers.isEmpty() && rows.isEmpty();
        }

        static NormalizedTable empty() {
            return new NormalizedTable(List.of(), List.of());
        }
    }

    /**
     * 规范化 sheet 为单张表：前 headerRows 行为表头，其余为数据行
     *
     * @param sheet      POI sheet
     * @param formatter  DataFormatter 实例（线程不安全，调用方持有）
     * @param evaluator  公式求值器，可空
     * @param headerRows 表头占用的行数，{@code >= 1}
     * @return 规范化结果；空 sheet 返回空表
     */
    public static NormalizedTable normalize(Sheet sheet,
                                            DataFormatter formatter,
                                            FormulaEvaluator evaluator,
                                            int headerRows) {
        if (headerRows < 1) {
            throw new IllegalArgumentException("headerRows must be >= 1, got " + headerRows);
        }

        int lastRowNum = sheet.getLastRowNum();
        if (lastRowNum < 0) {
            return NormalizedTable.empty();
        }

        int maxCol = computeMaxColumns(sheet, lastRowNum);
        if (maxCol == 0) {
            return NormalizedTable.empty();
        }

        // 步骤 1: 读取 sheet 到二维 grid（已应用 hyperlink wrap 与公式回退）
        String[][] grid = readGrid(sheet, lastRowNum, maxCol, formatter, evaluator);

        // 步骤 2: 展开合并单元格（grid 上原地填充）
        expandMergedRegions(grid, sheet.getMergedRegions(), lastRowNum, maxCol);

        // 步骤 3: 丢弃全空列（表头与数据全程为空的列，含中间与尾部）
        int[] cols = selectNonEmptyColumns(grid, 0, lastRowNum, maxCol);
        if (cols.length == 0) {
            return NormalizedTable.empty();
        }

        // 步骤 4: 前 headerRows 行展平为表头，其余收集为数据行
        int effectiveHeaderRows = Math.min(headerRows, lastRowNum + 1);
        List<String> headers = flattenHeaders(grid, 0, effectiveHeaderRows, cols);
        List<List<String>> rows = effectiveHeaderRows <= lastRowNum
                ? collectDataRows(grid, effectiveHeaderRows, lastRowNum, cols)
                : List.of();
        return new NormalizedTable(headers, rows);
    }

    /**
     * 计算 sheet 内最大列数（跨所有行）
     */
    private static int computeMaxColumns(Sheet sheet, int lastRowNum) {
        int maxCol = 0;
        for (int r = 0; r <= lastRowNum; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            int lastCellNum = row.getLastCellNum();
            if (lastCellNum > maxCol) {
                maxCol = lastCellNum;
            }
        }
        return maxCol;
    }

    /**
     * 选出非全空列：返回在 [startRow, endRow] 至少有一个非空 cell 的列索引（升序）
     * <p>
     * 全空列（表头与数据全程为空）不携带信息一律丢弃，既裁尾部空列，也裁夹在数据列中间的空列；
     * 仅表头空但有数据的列保留（数据本身有意义）
     */
    private static int[] selectNonEmptyColumns(String[][] grid, int startRow, int endRow, int maxCol) {
        List<Integer> kept = new ArrayList<>(maxCol);
        for (int c = 0; c < maxCol; c++) {
            boolean hasValue = false;
            for (int r = startRow; r <= endRow; r++) {
                String v = grid[r][c];
                if (v != null && !v.isEmpty()) {
                    hasValue = true;
                    break;
                }
            }
            if (hasValue) {
                kept.add(c);
            }
        }
        int[] cols = new int[kept.size()];
        for (int i = 0; i < cols.length; i++) {
            cols[i] = kept.get(i);
        }
        return cols;
    }

    /**
     * 读取 sheet 到二维数组，应用 hyperlink + 公式回退
     * <p>
     * 用 {@link Row.MissingCellPolicy#RETURN_NULL_AND_BLANK}：不存在的 cell 返回 null，
     * BLANK cell 仍返回 cell 实例（可携带 hyperlink）。这样空文字 + 超链接的场景能正确解析
     */
    private static String[][] readGrid(Sheet sheet, int lastRowNum, int maxCol,
                                       DataFormatter formatter, FormulaEvaluator evaluator) {
        String[][] grid = new String[lastRowNum + 1][maxCol];
        for (int r = 0; r <= lastRowNum; r++) {
            Row row = sheet.getRow(r);
            for (int c = 0; c < maxCol; c++) {
                String value = "";
                if (row != null) {
                    Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_NULL_AND_BLANK);
                    if (cell != null) {
                        String formatted = ExcelValueFormatter.format(cell, formatter, evaluator);
                        value = ExcelHyperlinkResolver.wrap(formatted, cell);
                        // 软删除约定：非空且划删除线的 cell，用 ~~值~~ 包裹原值
                        if (!value.isEmpty() && ExcelValueFormatter.isStrikethrough(cell)) {
                            value = STRIKETHROUGH_WRAP + value + STRIKETHROUGH_WRAP;
                        }
                    }
                }
                grid[r][c] = value;
            }
        }
        return grid;
    }

    /**
     * 把合并区域的左上角值复制到区域内所有 cell 位置
     */
    private static void expandMergedRegions(String[][] grid,
                                            List<CellRangeAddress> mergedRegions,
                                            int lastRowNum, int maxCol) {
        if (mergedRegions == null || mergedRegions.isEmpty()) {
            return;
        }
        for (CellRangeAddress region : mergedRegions) {
            int firstRow = region.getFirstRow();
            int firstCol = region.getFirstColumn();
            if (firstRow < 0 || firstRow > lastRowNum || firstCol < 0 || firstCol >= maxCol) {
                continue;
            }
            String value = grid[firstRow][firstCol];
            if (value == null || value.isEmpty()) {
                continue;
            }
            int rEnd = Math.min(region.getLastRow(), lastRowNum);
            int cEnd = Math.min(region.getLastColumn(), maxCol - 1);
            for (int r = firstRow; r <= rEnd; r++) {
                for (int c = firstCol; c <= cEnd; c++) {
                    grid[r][c] = value;
                }
            }
        }
    }

    /**
     * 展平前 N 行为单行表头：相邻相同值合并（避免合并单元格展开后的重复）
     */
    private static List<String> flattenHeaders(String[][] grid, int startRow, int headerRows, int[] cols) {
        List<String> headers = new ArrayList<>(cols.length);
        for (int c : cols) {
            StringBuilder sb = new StringBuilder();
            String prev = null;
            for (int r = startRow; r < startRow + headerRows; r++) {
                String v = grid[r][c];
                if (v == null || v.isEmpty()) {
                    continue;
                }
                if (v.equals(prev)) {
                    continue;
                }
                if (!sb.isEmpty()) {
                    sb.append(HEADER_SEPARATOR);
                }
                sb.append(v);
                prev = v;
            }
            headers.add(sb.toString());
        }
        return headers;
    }

    /**
     * 收集数据行（跳过全空）
     */
    private static List<List<String>> collectDataRows(String[][] grid, int startRow,
                                                      int endRow, int[] cols) {
        List<List<String>> rows = new ArrayList<>();
        for (int r = startRow; r <= endRow; r++) {
            List<String> rowValues = new ArrayList<>(cols.length);
            boolean allEmpty = true;
            for (int c : cols) {
                String v = grid[r][c];
                if (v != null && !v.isEmpty()) {
                    allEmpty = false;
                }
                rowValues.add(v == null ? "" : v);
            }
            if (!allEmpty) {
                rows.add(rowValues);
            }
        }
        return rows;
    }
}
```

---

## 6.1c-4 `core/parser/excel/ExcelDocumentParser.java`

```java
package org.example.testrag.core.parser.excel;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.DocumentParser;
import org.example.testrag.core.parser.ParserType;
import org.example.testrag.core.parser.excel.ExcelTableNormalizer.NormalizedTable;
import org.example.testrag.core.parser.model.Block;
import org.example.testrag.core.parser.model.HeadingBlock;
import org.example.testrag.core.parser.model.ParsedDocument;
import org.example.testrag.core.parser.model.Provenance;
import org.example.testrag.core.parser.model.TableBlock;
import org.example.testrag.knowledge.ingestion.ParseProfile;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Excel 文档解析器（Apache POI）
 * <p>
 * 单元格规范化交给 {@link ExcelTableNormalizer}：合并单元格展开填充、多行表头展平拼接、超链接内联为
 * {@code [text](url)}、公式求值并在失败时回退缓存值或公式字符串
 */
@Slf4j
@Component
public class ExcelDocumentParser implements DocumentParser {

    public static final String OPT_SOURCE_FILE = "sourceFile";
    public static final String OPT_HEADER_ROWS = "headerRows";

    private static final int DEFAULT_HEADER_ROWS = 1;

    @Override
    public String getParserType() {
        return ParserType.EXCEL_POI.getType();
    }

    /**
     * 快速档承担全部表格类，含 Tika 的两个 Office 家族别名：纯字节探测（无文件名）时 xlsx / doc 都回落到
     * 它们且无法再区分，交给 POI 通用读取
     */
    @Override
    public Map<ParseProfile, Set<String>> supportedMimeTypes() {
        return Map.of(ParseProfile.FAST, Set.of(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel",
                "application/x-tika-msoffice",
                "application/x-tika-ooxml"
        ));
    }

    @Override
    public ParsedDocument parseStructured(byte[] content, String mimeType, Map<String, Object> options) {
        if (content == null || content.length == 0) {
            return ParsedDocument.of(List.of());
        }

        String sourceFile = extractString(options);
        int headerRows = extractInt(options);

        List<Block> blocks = new ArrayList<>();
        int totalSheets;

        try (ByteArrayInputStream is = new ByteArrayInputStream(content);
             Workbook workbook = WorkbookFactory.create(is)) {

            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();

            totalSheets = workbook.getNumberOfSheets();
            for (int i = 0; i < totalSheets; i++) {
                if (workbook.isSheetHidden(i) || workbook.isSheetVeryHidden(i)) {
                    log.info("跳过隐藏 sheet[{}]，不纳入解析结果", workbook.getSheetName(i));
                    continue;
                }
                Sheet sheet = workbook.getSheetAt(i);
                blocks.addAll(buildSheetBlocks(sheet, sourceFile, headerRows, formatter, evaluator));
            }
        } catch (Exception e) {
            log.error("Excel 解析失败，MIME 类型: {}, 文件大小: {} bytes", mimeType, content.length, e);
            throw new ServiceException("Excel 解析失败: " + e.getMessage());
        }

        return ParsedDocument.of(blocks, Map.of(
                "parser", getParserType(),
                "mimeType", mimeType == null ? "" : mimeType,
                "totalSheets", totalSheets,
                // 只数表格：每个 sheet 还额外产一个承载 sheet 名的 HeadingBlock
                "parsedTables", blocks.stream().filter(TableBlock.class::isInstance).count(),
                "headerRows", headerRows
        ));
    }

    /**
     * 规范化 sheet 为单张表，产出 0 或 2 个 Block
     * <p>
     * sheet 名走 {@code HeadingBlock} 而不是自建一套上下文字段：H1 的顶级重置语义正好是 sheet 之间的关系，
     * 交给 {@code HeadingHandler} 维护 outlinePath 后，sheet 名自然落到向量文本前缀、outline 列与 ES outline 字段
     */
    private List<Block> buildSheetBlocks(Sheet sheet, String sourceFile, int headerRows,
                                         DataFormatter formatter, FormulaEvaluator evaluator) {
        NormalizedTable table = ExcelTableNormalizer.normalize(sheet, formatter, evaluator, headerRows);
        if (table.isEmpty()) {
            log.debug("Sheet [{}] 为空，跳过", sheet.getSheetName());
            return List.of();
        }

        Provenance prov = Provenance.ofExcelCell(sourceFile, sheet.getSheetName());
        return List.of(
                new HeadingBlock(prov, 1, sheet.getSheetName()),
                new TableBlock(prov, table.headers(), table.rows())
        );
    }

    private static String extractString(Map<String, Object> options) {
        if (options == null) {
            return "";
        }
        Object v = options.get(ExcelDocumentParser.OPT_SOURCE_FILE);
        return v == null ? "" : v.toString();
    }

    private static int extractInt(Map<String, Object> options) {
        if (options == null) {
            return ExcelDocumentParser.DEFAULT_HEADER_ROWS;
        }
        Object v = options.get(ExcelDocumentParser.OPT_HEADER_ROWS);
        if (v == null) {
            return ExcelDocumentParser.DEFAULT_HEADER_ROWS;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return ExcelDocumentParser.DEFAULT_HEADER_ROWS;
        }
    }
}
```
