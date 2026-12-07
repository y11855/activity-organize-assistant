package com.aiapp.activityassistant.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 自动填充 createTime / updateTime。
 *
 * <p>配合 {@code BaseEntity} 上的 {@code FieldFill} 生效，业务代码无需显式赋值，
 * 使用 strict 版本是为了在字段已有值时尊重调用方写入。</p>
 */
@Component
public class MyMetaObjectHandler implements MetaObjectHandler {

    /** 插入时同时填充创建时间与更新时间 */
    @Override
    public void insertFill(MetaObject metaObject) {
        this.strictInsertFill(metaObject, "createTime", LocalDateTime.class, LocalDateTime.now());
        this.strictInsertFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
    }

    /** 更新时只刷新更新时间，创建时间保持原值 */
    @Override
    public void updateFill(MetaObject metaObject) {
        this.strictUpdateFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
    }
}
