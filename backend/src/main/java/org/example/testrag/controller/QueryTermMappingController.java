package org.example.testrag.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.controller.request.QueryTermMappingCreateRequest;
import org.example.testrag.controller.request.QueryTermMappingPageRequest;
import org.example.testrag.controller.request.QueryTermMappingUpdateRequest;
import org.example.testrag.controller.vo.QueryTermMappingVO;
import org.example.testrag.service.QueryTermMappingService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 关键词映射接口
 */
@RestController
@RequiredArgsConstructor
public class QueryTermMappingController {

    private final QueryTermMappingService queryTermMappingService;

    /**
     * 分页查询关键词映射
     *
     * <p>current（页码，默认 1）与 size（每页条数，默认 10）由 Spring MVC 自动绑定，
     * keyword 可选，非空时对源词 / 目标词做模糊匹配。
     *
     * @param requestParam 分页查询入参
     * @return 分页结果
     */
    @GetMapping("/mappings")
    public Result<IPage<QueryTermMappingVO>> pageQuery(QueryTermMappingPageRequest requestParam) {
        return Results.success(queryTermMappingService.pageQuery(requestParam));
    }

    /**
     * 新增关键词映射
     *
     * <p>sourceTerm / targetTerm 为必填；matchType 默认 1、priority 默认 0、
     * enabled 默认 true。新增成功后后端自动清除 Redis 缓存。
     *
     * @param requestParam 新增入参
     * @return 新记录的主键 id
     */
    @PostMapping("/mappings")
    public Result<String> create(@RequestBody QueryTermMappingCreateRequest requestParam) {
        return Results.success(queryTermMappingService.create(requestParam));
    }

    /**
     * 部分更新关键词映射
     *
     * <p>请求体中仅需传入要覆盖的字段，null 字段保持原值。
     * 更新成功后后端自动清除 Redis 缓存。
     *
     * @param id           要更新的记录主键
     * @param requestParam 更新入参
     * @return 空
     */
    @PutMapping("/mappings/{id}")
    public Result<Void> update(@PathVariable String id, @RequestBody QueryTermMappingUpdateRequest requestParam) {
        queryTermMappingService.update(id, requestParam);
        return Results.success(null);
    }

    /**
     * 查询单条关键词映射详情
     *
     * <p>按主键查询，返回完整 VO（含 id、源词、目标词、匹配类型、优先级、启用状态、备注、创建/更新时间）。
     * 记录不存在或已被逻辑删除时，返回 ClientException。
     *
     * @param id 记录主键
     * @return 映射规则 VO
     */
    @GetMapping("/mappings/{id}")
    public Result<QueryTermMappingVO> queryById(@PathVariable String id) {
        return Results.success(queryTermMappingService.queryById(id));
    }

    /**
     * 删除关键词映射（逻辑删除）
     *
     * <p>后端执行逻辑删除（UPDATE SET deleted=1），删除成功后自动清除 Redis 缓存。
     *
     * @param id 要删除的记录主键
     * @return 空
     */
    @DeleteMapping("/mappings/{id}")
    public Result<Void> delete(@PathVariable String id) {
        queryTermMappingService.delete(id);
        return Results.success(null);
    }
}
