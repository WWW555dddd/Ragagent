package org.example.testrag.qa.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.example.testrag.qa.dao.entity.QaMessageDO;

@Mapper
public interface QaMessageMapper extends BaseMapper<QaMessageDO> {
}
