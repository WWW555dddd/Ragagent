完整代码到手。功能6 的 describe() 主体（4 个 BudgetField 定义 + 档位选项 + 文案 + 取值范围）完整保留，只把`profileExtensions` 来源从`ParserRegistry + DisplayType` 换成硬编码常量、去掉`@PostConstruct` 自检。下面是提示词。

# 功能6 · 摄取配置 schema 端点完整复刻提示词
## 定位
`GET /knowledge-base/docs/ingestion-spec-schema` ——下发摄取配置表单 schema 给前端动态渲染。基于已落地的`IngestionSpecCodec` +`ChunkBudget` +`ParseProfile` 。

## 依赖处理（替换 ParserRegistry/DisplayType）
ragent 原依赖 testrag 处理 `parserRegistry.profileSensitiveMimeTypes()` 硬编码 表格类扩展名常量`csv/xls/xlsx` （Excel/CSV 是当前唯一档位有别的格式） `DisplayType.of(mime).extensions()` 同上硬编码，不再逐 MIME→DisplayType→extensions 推导 `@PostConstruct` 自检（档位文案覆盖校验） 删除 ——无 ParserRegistry 可校验，硬编码后自检无意义 `ServiceException` 不再需要（自检删了）
 describe() 的主体（4 个 BudgetField 字段定义 + 档位选项 + 文案 + 取值范围） 100% 完整保留 ，只换 profileExtensions 的来源。TODO 标注：等解析器框架（阶段6.1）就绪后，把硬编码换回`parserRegistry.profileSensitiveMimeTypes()` 推导。
## 文件 1：IngestionSpecSchemaVO.java（新增，完整移植）
`knowledge/controller/vo/IngestionSpecSchemaVO.java`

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

`package org.example.testrag.knowledge.controller.vo;

import java.util.List;

/**
 * 文档级摄取配置的表单 schema
 * <p>
 * 前端按这份 schema 动态渲染表单，后端加一个参数不需要改前端
 *
 * @param parseProfileLabel      档位选项的字段名，与选项名一起下发，免得两端各存一半改一处漏一处
 * @param parseProfiles          可选解析档位
 * @param parseProfileExtensions 档位真正有区别的文件扩展名，其余格式前端不得展示档位选项
 * @param budgetFields           分块预算字段定义
 * @param wholeDocumentSentinel  整文档不分块的哨兵取值
 */
public record IngestionSpecSchemaVO(String parseProfileLabel,
                                    List<Option> parseProfiles,
                                    List<String> parseProfileExtensions,
                                    List<BudgetField> budgetFields,
                                    int wholeDocumentSentinel) {

    /**
     * @param value 提交值
     * @param label 展示名
     * @param hint  说明
     */
    public record Option(String value, String label, String hint) {
    }

    /**
     * @param key            提交键
     * @param label          展示名
     * @param defaultValue   默认值
     * @param min            允许最小值，越界由构造期拦下
     * @param max            允许最大值，越界由构造期拦下
     * @param recommendedMin 建议区间下界，界面只展示这一段
     * @param recommendedMax 建议区间上界
     * @param hint           一句话说明，常驻展示
     * @param detail         调参说明，前端收进悬浮层
     */
    public record BudgetField(String key, String label, int defaultValue, int min, int max,
                              int recommendedMin, int recommendedMax, String hint, String detail) {
    }
}`

## 文件 2：IngestionSpecSchemaProvider.java（新增，describe 完整，profileExtensions 硬编码）
`knowledge/ingestion/IngestionSpecSchemaProvider.java` （与 IngestionSpecCodec 同包，符合"同居一包说同一份 spec 两面"的设计）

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

`package org.example.testrag.knowledge.ingestion;

import org.example.testrag.knowledge.controller.vo.IngestionSpecSchemaVO;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 文档级摄取配置的表单 schema 下发：单点
 * <p>
 * 与 {@link IngestionSpecCodec} 同居一包，说的是同一份 spec 的两面——一个管怎么读写校验，
 * 一个管它长什么样、每个字段该填多少，故线路上的键名与哨兵值一律取自 codec，不在此另立第二份；
 * 只暴露用户真正能控的解析档位与块预算，取值范围一并下发，前端不必自己维护一份校验规则
 */
@Component
public class IngestionSpecSchemaProvider {

    /**
     * 档位选项在界面上的字段名：命名操作人员看得见的事实
     * <p>
     * "快速 / 保真"命名的是引擎的成本换保真度权衡轴，而操作人员手上只有一份文件，他答不出"我需要
     * 多少保真度"，只答得出"这张表有没有合并单元格"，所以直接问表格是什么结构
     */
    private static final String PARSE_PROFILE_LABEL = "表格结构";

    /**
     * 档位真正有区别的文件扩展名
     * <p>
     * ragent 原版从 ParserRegistry.profileSensitiveMimeTypes() 推导，当前解析器框架（阶段6.1）未就绪，
     * 硬编码为表格类扩展名。TODO 等 ParserRegistry 就绪后换回推导
     */
    private static final List<String> PROFILE_SENSITIVE_EXTENSIONS =
            List.of("csv", "xls", "xlsx");

    /**
     * 装配表单 schema
     * <p>
     * 取值范围的权威在 {@link ChunkBudget} 的构造期，此处只是把同一份数字告诉前端；
     * 字段名与选项名一并下发，这三段文案要互相说得通（"表格结构"配"规整 / 复杂表格"）
     */
    public IngestionSpecSchemaVO describe() {
        ChunkBudget defaults = ChunkBudget.defaults();
        List<IngestionSpecSchemaVO.Option> profiles = List.of(
                new IngestionSpecSchemaVO.Option(ParseProfile.FAST.getCode(), "规整表格",
                        "一行一条记录、表头只有一层，秒级完成"),
                new IngestionSpecSchemaVO.Option(ParseProfile.FIDELITY.getCode(), "复杂表格",
                        "有合并单元格、多层表头或跨页表格；需要数十秒，走外部解析服务"));
        // hint 答"这个数是什么"、detail 答"调大调小会怎样"，都不是把字段名换句话说一遍
        List<IngestionSpecSchemaVO.BudgetField> fields = List.of(
                new IngestionSpecSchemaVO.BudgetField(IngestionSpecCodec.KEY_MAX_CHARS, "块大小", defaults.maxChars(),
                        1, ChunkBudget.MAX_CHARS_LIMIT, 512, ChunkBudget.MAX_CHARS_LIMIT,
                        "一段目标放多少字",
                        "这是目标，不是硬上限。为保住整章或整张表不被切开，一段最多能撑到「块大小 × 结构容忍倍数」。"
                                + "调小则检索更精准，但每段带的上下文更少"),
                new IngestionSpecSchemaVO.BudgetField(IngestionSpecCodec.KEY_OVERLAP_CHARS, "块重叠", defaults.overlapChars(),
                        0, ChunkBudget.MAX_CHARS_LIMIT - 1, 64, 1024,
                        "相邻两段重复多少字",
                        "只在单个段落超过块大小、必须拦腰切开时才生效，多数段落到不了这一步。它同时是切口回退找"
                                + "句号的最大距离，填太小会切在句子中间。默认取块大小的 1/" + ChunkBudget.OVERLAP_DIVISOR
                                + "，且必须小于块大小"),
                new IngestionSpecSchemaVO.BudgetField(IngestionSpecCodec.KEY_ROWS_PER_CHUNK, "表格每块行数", defaults.rowsPerChunk(),
                        1, ChunkBudget.ROWS_PER_CHUNK_LIMIT, 20, 50,
                        "表格每段放多少数据行",
                        "列多、每格字数长的表要调小"),
                new IngestionSpecSchemaVO.BudgetField(IngestionSpecCodec.KEY_TOLERANCE_FACTOR, "结构容忍倍数",
                        defaults.toleranceFactor(), 1, ChunkBudget.TOLERANCE_FACTOR_LIMIT, 2, 4,
                        "一段最多可超出块大小的倍数",
                        "为保住整章、整张表、整个代码块不被切开，允许一段撑到块大小的几倍。填 1 就是严格按块大小切，"
                                + "章节会被切碎；调大则块更完整，但检索更粗、单次问答塞给模型的上下文也更多"));
        return new IngestionSpecSchemaVO(
                PARSE_PROFILE_LABEL, profiles, PROFILE_SENSITIVE_EXTENSIONS, fields, IngestionSpecCodec.WHOLE_DOCUMENT_SENTINEL);
    }
}`

## 文件 3：Controller 加 schema 端点
`KnowledgeDocumentController` 注入`IngestionSpecSchemaProvider` ，追加端点：

Java

1

`    private final IngestionSpecSchemaProvider ingestionSpecSchemaProvider;`

Java

1
2
3
4
5
6
7

`    /**
     * 获取摄取配置表单 schema（前端动态渲染上传弹窗字段）
     */
    @GetMapping("/knowledge-base/docs/ingestion-spec-schema")
    public Result<IngestionSpecSchemaVO> getIngestionSpecSchema() {
        return Results.success(ingestionSpecSchemaProvider.describe());
    }`

补 import：`IngestionSpecSchemaProvider` 、`IngestionSpecSchemaVO` 。

## 关键技术点
1. 字段 key 与 codec 共用常量 ：`IngestionSpecCodec.KEY_MAX_CHARS` 等。前端提交的键名、后端读取的键名、schema 下发的键名 三处同源 ——任一处改键名，另两处自动跟随。若各自硬编码字符串，改一处就静默走默认值，前端照提交后端照入库，无报错
2. 取值范围与 ChunkBudget 构造期同源 ：`min/max` 取`ChunkBudget.MAX_CHARS_LIMIT` 等常量。前端校验范围和后端构造期校验 同一份数字 ，前端放过的不可能被后端拒，后端拒的前端先拦
3. 哨兵值与 codec 同源 ：`wholeDocumentSentinel = IngestionSpecCodec.WHOLE_DOCUMENT_SENTINEL(-1)` 。前端用 -1 表示"整篇不分块"，落库时 codec 把 -1 翻译成`Integer.MAX_VALUE` ，出参再翻回 -1——三处同源不会出现天文数字
4. hint/detail 文案分层 ：hint 一句话常驻（答"这数是什么"），detail 长说明收悬浮层（答"调大调小会怎样"）。并排铺开就是一堵墙，故分层
5. profileExtensions 硬编码的取舍 ：ragent 原版从 ParserRegistry 推导（"加解析器自动跟随"），testrag 解析器未就绪，硬编码`csv/xls/xlsx` 先闭环。代价：未来加非表格格式的档位区别要手改两处。TODO 标注等 6.1 换回推导
6. 档位文案只覆盖表格类 ：两档叫"规整/复杂表格"，因为当前只有表格格式档位有别。若未来 PDF 也认领保真档，这份文案对着 PDF 谈表头就不通——届时要么改文案，要么按格式分别下发（ragent 原版用 @PostConstruct 自检这个不变式，硬编码版删了自检，靠人工保证）