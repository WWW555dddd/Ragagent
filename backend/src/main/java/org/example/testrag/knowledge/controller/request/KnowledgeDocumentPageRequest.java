package org.example.testrag.knowledge.controller.request;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 知识库文档分页查询请求参数
 *
 * <p>继承 MyBatis-Plus {@link Page}，current（页码，默认 1）与 size（每页条数，默认 10）
 * 由 Spring MVC 自动绑定，仅需额外声明 status / keyword 字段。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class KnowledgeDocumentPageRequest extends Page {

    /** 文档状态过滤：pending / running / failed / success（非空时精确匹配） */
    private String status;

    /** 关键词：非空时对 doc_name 做 LIKE 模糊匹配 */
    private String keyword;
}
