package org.example.testrag.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.controller.request.QueryTermMappingCreateRequest;
import org.example.testrag.controller.request.QueryTermMappingPageRequest;
import org.example.testrag.controller.request.QueryTermMappingUpdateRequest;
import org.example.testrag.controller.vo.QueryTermMappingVO;

/**
 * 关键词映射服务
 */
public interface QueryTermMappingService {

    /**
     * 分页查询关键词映射
     *
     * <p>keyword 非空时对 source_term / target_term 做 LIKE 模糊匹配；
     * 排序固定为 priority ASC, update_time DESC。
     *
     * @param requestParam 分页查询入参
     * @return 分页结果
     */
    IPage<QueryTermMappingVO> pageQuery(QueryTermMappingPageRequest requestParam);

    /**
     * 新增一条关键词映射规则
     *
     * <p>sourceTerm / targetTerm 为必填；matchType 默认 1（精确匹配）、
     * priority 默认 0、enabled 默认 true。新增成功后自动清除 Redis 缓存，
     * 下次查询触发回源加载。
     *
     * @param requestParam 新增入参
     * @return 新记录的主键 id
     */
    String create(QueryTermMappingCreateRequest requestParam);

    /**
     * 部分更新关键词映射
     *
     * <p>所有字段均可为 null；null 表示该字段不参与更新，
     * 仅覆盖非 null 字段。更新成功后自动清除 Redis 缓存。
     *
     * @param id           要更新的记录主键
     * @param requestParam 更新入参
     */
    void update(String id, QueryTermMappingUpdateRequest requestParam);

    /**
     * 查询单条关键词映射详情
     *
     * <p>按主键查询，返回完整 VO。读操作，不涉及缓存变更。
     * 若记录不存在或已被逻辑删除，抛出 ClientException。
     *
     * @param id 要查询的记录主键
     * @return 映射规则 VO
     */
    QueryTermMappingVO queryById(String id);

    /**
     * 删除关键词映射（逻辑删除）
     *
     * <p>对带 @TableLogic 的 DO 执行 deleteById 实际为 UPDATE SET deleted=1。
     * 删除成功后自动清除 Redis 缓存，防止问答链路命中已删除的规则。
     *
     * @param id 要删除的记录主键
     */
    void delete(String id);
}
