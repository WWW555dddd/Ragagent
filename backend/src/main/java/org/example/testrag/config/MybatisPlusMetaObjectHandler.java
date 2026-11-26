package org.example.testrag.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.example.testrag.common.context.UserContext;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * MyBatis-Plus 字段自动填充：配合 DO 上的 @TableField(fill = ...) 使用
 *
 * <p>自动填充三类字段：
 * <ul>
 *   <li>createTime / updateTime：时间戳，每次 insert / update 都填</li>
 *   <li>createBy：创建人，仅 insert 时填，从 UserContext.getUserId() 取</li>
 *   <li>updateBy：更新人，insert 和 update 时都填，从 UserContext.getUserId() 取</li>
 * </ul>
 *
 * <p>使用 strictInsertFill / strictUpdateFill 严格匹配字段名 + 类型，
 * 只有当 DO 上声明了对应 @TableField(fill = ...) 时才会生效，
 * 避免误填未注解的字段。UserContext.getUserId() 在未登录时返回 null，
 * strict 方法会自动跳过 null，不会把数据库已有值覆盖成 null。
 */
@Component
public class MybatisPlusMetaObjectHandler implements MetaObjectHandler {

    @Override
    public void insertFill(MetaObject metaObject) {
        Date now = new Date();
        this.strictInsertFill(metaObject, "createTime", Date.class, now);
        this.strictInsertFill(metaObject, "updateTime", Date.class, now);
        String userId = UserContext.getUserId();
        this.strictInsertFill(metaObject, "createBy", String.class, userId);
        this.strictInsertFill(metaObject, "updateBy", String.class, userId);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        this.strictUpdateFill(metaObject, "updateTime", Date.class, new Date());
        String userId = UserContext.getUserId();
        this.strictUpdateFill(metaObject, "updateBy", String.class, userId);
    }
}
