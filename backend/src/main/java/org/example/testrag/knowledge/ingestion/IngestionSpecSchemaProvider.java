package org.example.testrag.knowledge.ingestion;

import org.example.testrag.common.convention.exception.ServiceException;
import org.example.testrag.core.parser.registry.ParserRegistry;
import org.example.testrag.knowledge.controller.vo.IngestionSpecSchemaVO;
import org.example.testrag.rag.util.DisplayType;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
public class IngestionSpecSchemaProvider {

    /**
     * 档位选项在界面上的字段名：命名操作人员看得见的事实
     * <p>
     * "快速 / 保真"命名的是引擎的成本换保真度权衡轴，而操作人员手上只有一份文件，他答不出"我需要
     * 多少保真度"，只答得出"这张表有没有合并单元格"，所以直接问表格是什么结构
     */
    private static final String PARSE_PROFILE_LABEL = "表格结构";

    private final ParserRegistry parserRegistry;

    /**
     * 启动自检：档位文案（规整 / 复杂表格）只覆盖表格类
     * <p>
     * 凡是「不同档位落到不同解析器」的 MIME（{@link ParserRegistry#profileSensitiveMimeTypes()}），
     * 其展示类型必须都是表格；一旦某个非表格 MIME 被认领为非兜底档，说明档位文案与真实分档脱节，
     * 应在启动期直接失败，而不是让前端把 PDF 也标成「规整 / 复杂表格」让用户选
     */
    @PostConstruct
    void checkProfileCopyCoversAllSensitiveFormats() {
        List<String> nonTabular = parserRegistry.profileSensitiveMimeTypes().stream()
                .filter(mime -> !DisplayType.of(null, mime).isTabular())
                .sorted()
                .toList();
        if (!nonTabular.isEmpty()) {
            throw new ServiceException("档位文案只覆盖表格类，以下 MIME 已认领非兜底档却不是表格，文案需跟着改：" + nonTabular);
        }
    }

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
        // 「哪些文件真正受档位影响」唯一来源是 ParserRegistry：分档 MIME → 展示类型 → 扩展名，
        // 不再在本类硬编码第二份扩展名清单，新增档位差异格式时此处自动跟着变
        List<String> profileExtensions = parserRegistry.profileSensitiveMimeTypes().stream()
                .map(mime -> DisplayType.of(null, mime))
                .filter(type -> type != DisplayType.OTHER)
                .flatMap(type -> type.extensions().stream())
                .distinct()
                .sorted()
                .toList();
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
                PARSE_PROFILE_LABEL, profiles, profileExtensions, fields, IngestionSpecCodec.WHOLE_DOCUMENT_SENTINEL);
    }
}
