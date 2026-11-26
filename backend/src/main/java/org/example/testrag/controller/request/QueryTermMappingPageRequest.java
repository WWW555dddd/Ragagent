package org.example.testrag.controller.request;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 关键词映射分页查询请求参数
 *
 * <p>继承 MyBatis-Plus {@link Page}，current（页码，默认 1）与 size（每页条数，默认 10）
 * 由 Spring MVC 自动绑定，仅需额外声明 keyword 字段。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class QueryTermMappingPageRequest extends Page {

    /**
     * 关键词：非空时对 source_term / target_term 做 LIKE 模糊匹配
     */
    private String keyword;
}
