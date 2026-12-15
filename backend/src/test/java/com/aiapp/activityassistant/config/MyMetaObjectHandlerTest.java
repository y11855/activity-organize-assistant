package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.entity.Activity;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：自动填充 createTime/updateTime。
 */
class MyMetaObjectHandlerTest {

    @Test
    @DisplayName("插入时填充创建与更新时间，更新时只刷新更新时间")
    void fillsAuditTimes() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), Activity.class);
        MyMetaObjectHandler handler = new MyMetaObjectHandler();
        Activity activity = new Activity();
        MetaObject metaObject = SystemMetaObject.forObject(activity);

        handler.insertFill(metaObject);

        assertNotNull(activity.getCreateTime());
        assertNotNull(activity.getUpdateTime());

        LocalDateTime oldCreate = activity.getCreateTime();
        activity.setUpdateTime(null);
        handler.updateFill(metaObject);

        assertEquals(oldCreate, activity.getCreateTime());
        assertNotNull(activity.getUpdateTime());
    }
}
