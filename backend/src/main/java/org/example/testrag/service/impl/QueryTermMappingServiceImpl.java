package org.example.testrag.service.impl;

import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.controller.request.QueryTermMappingCreateRequest;
import org.example.testrag.controller.request.QueryTermMappingPageRequest;
import org.example.testrag.controller.request.QueryTermMappingUpdateRequest;
import org.example.testrag.controller.vo.QueryTermMappingVO;
import org.example.testrag.core.rewrite.QueryTermMappingCacheManager;
import org.example.testrag.dao.entity.QueryTermMappingDO;
import org.example.testrag.dao.mapper.QueryTermMappingMapper;
import org.example.testrag.service.QueryTermMappingService;
import org.springframework.stereotype.Service;

/**
 * 关键词映射服务实现
 */
@Service
@RequiredArgsConstructor
public class QueryTermMappingServiceImpl implements QueryTermMappingService {

    private final QueryTermMappingMapper queryTermMappingMapper;
    private final QueryTermMappingCacheManager queryTermMappingCacheManager;

    @Override
    public IPage<QueryTermMappingVO> pageQuery(QueryTermMappingPageRequest requestParam) {
        String keyword = requestParam.getKeyword();
        if (keyword != null) {
            keyword = keyword.trim();
            if (keyword.isEmpty()) {
                keyword = null;
            }
        }
        // lambda 捕获要求 effectively final，单独承接清洗后的关键词
        final String fuzzyKeyword = keyword;
        Page<QueryTermMappingDO> page = new Page<>(requestParam.getCurrent(), requestParam.getSize());
        IPage<QueryTermMappingDO> result = queryTermMappingMapper.selectPage(page,
                Wrappers.lambdaQuery(QueryTermMappingDO.class)
                        .and(fuzzyKeyword != null, wrapper -> wrapper
                                .like(QueryTermMappingDO::getSourceTerm, fuzzyKeyword)
                                .or()
                                .like(QueryTermMappingDO::getTargetTerm, fuzzyKeyword))
                        .orderByAsc(QueryTermMappingDO::getPriority)
                        .orderByDesc(QueryTermMappingDO::getUpdateTime));
        return result.convert(this::toVO);
    }

    /**
     * DO 转 VO：不暴露 createBy / updateBy / deleted，enabled 由 0/1 转为 Boolean
     */
    private QueryTermMappingVO toVO(QueryTermMappingDO record) {
        QueryTermMappingVO vo = new QueryTermMappingVO();
        vo.setId(String.valueOf(record.getId()));
        vo.setDomain(record.getDomain());
        vo.setSourceTerm(record.getSourceTerm());
        vo.setTargetTerm(record.getTargetTerm());
        vo.setMatchType(record.getMatchType());
        vo.setPriority(record.getPriority());
        vo.setEnabled(record.getEnabled() != null && record.getEnabled() == 1);
        vo.setRemark(record.getRemark());
        vo.setCreateTime(record.getCreateTime());
        vo.setUpdateTime(record.getUpdateTime());
        return vo;
    }

    @Override
    public String create(QueryTermMappingCreateRequest requestParam) {
        Assert.notNull(requestParam, () -> new ClientException("请求不能为空"));
        String sourceTerm = StrUtil.trimToNull(requestParam.getSourceTerm());
        String targetTerm = StrUtil.trimToNull(requestParam.getTargetTerm());
        Assert.notBlank(sourceTerm, () -> new ClientException("原始词不能为空"));
        Assert.notBlank(targetTerm, () -> new ClientException("目标词不能为空"));

        QueryTermMappingDO record = new QueryTermMappingDO();
        record.setDomain(StrUtil.trimToNull(requestParam.getDomain()));
        record.setSourceTerm(sourceTerm);
        record.setTargetTerm(targetTerm);
        record.setMatchType(requestParam.getMatchType() != null ? requestParam.getMatchType() : 1);
        record.setPriority(requestParam.getPriority() != null ? requestParam.getPriority() : 0);
        record.setEnabled(requestParam.getEnabled() != null ? (requestParam.getEnabled() ? 1 : 0) : 1);
        record.setRemark(StrUtil.trimToNull(requestParam.getRemark()));

        queryTermMappingMapper.insert(record);
        queryTermMappingCacheManager.clearCache();
        return String.valueOf(record.getId());
    }

    /**
     * 根据主键加载一条未删除的映射规则
     *
     * @param id 主键
     * @return 映射规则 DO
     * @throws ClientException 记录不存在（或已被逻辑删除）
     */
    private QueryTermMappingDO loadById(String id) {
        QueryTermMappingDO record = queryTermMappingMapper.selectById(id);
        Assert.notNull(record, () -> new ClientException("映射规则不存在"));
        return record;
    }

    @Override
    public void update(String id, QueryTermMappingUpdateRequest requestParam) {
        Assert.notNull(requestParam, () -> new ClientException("请求不能为空"));
        QueryTermMappingDO record = loadById(id);

        if (requestParam.getDomain() != null) {
            record.setDomain(StrUtil.trimToNull(requestParam.getDomain()));
        }
        if (requestParam.getSourceTerm() != null) {
            String sourceTerm = StrUtil.trimToNull(requestParam.getSourceTerm());
            Assert.notBlank(sourceTerm, () -> new ClientException("原始词不能为空"));
            record.setSourceTerm(sourceTerm);
        }
        if (requestParam.getTargetTerm() != null) {
            String targetTerm = StrUtil.trimToNull(requestParam.getTargetTerm());
            Assert.notBlank(targetTerm, () -> new ClientException("目标词不能为空"));
            record.setTargetTerm(targetTerm);
        }
        if (requestParam.getMatchType() != null) {
            record.setMatchType(requestParam.getMatchType());
        }
        if (requestParam.getPriority() != null) {
            record.setPriority(requestParam.getPriority());
        }
        if (requestParam.getEnabled() != null) {
            record.setEnabled(requestParam.getEnabled() ? 1 : 0);
        }
        if (requestParam.getRemark() != null) {
            record.setRemark(StrUtil.trimToNull(requestParam.getRemark()));
        }

        queryTermMappingMapper.updateById(record);
        queryTermMappingCacheManager.clearCache();
    }

    @Override
    public QueryTermMappingVO queryById(String id) {
        QueryTermMappingDO record = loadById(id);
        return toVO(record);
    }

    @Override
    public void delete(String id) {
        QueryTermMappingDO record = loadById(id);
        queryTermMappingMapper.deleteById(record.getId());
        queryTermMappingCacheManager.clearCache();
    }
}
