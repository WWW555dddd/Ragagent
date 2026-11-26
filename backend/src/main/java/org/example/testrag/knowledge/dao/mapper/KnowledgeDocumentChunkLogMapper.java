package org.example.testrag.knowledge.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.knowledge.dao.entity.KnowledgeDocumentChunkLogDO;

/**
 * 知识库文档分块日志 Mapper
 */
@Mapper
public interface KnowledgeDocumentChunkLogMapper extends BaseMapper<KnowledgeDocumentChunkLogDO> {
}
