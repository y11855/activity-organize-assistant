package com.aiapp.activityassistant.common.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实体基类：统一主键、审计字段、逻辑删除
 * <ul>
 *   <li>id：雪花算法生成的 64 位 Long，全局唯一、趋势递增</li>
 *   <li>createTime / updateTime：由 MyMetaObjectHandler 自动填充</li>
 *   <li>deleted：逻辑删除标记，MyBatis-Plus 查询自动追加 deleted = 0</li>
 * </ul>
 */
@Data
public abstract class BaseEntity implements Serializable {

    /** 主键：雪花 ID，插入时由 MyBatis-Plus 生成并回填 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 创建时间：插入时自动填充，业务代码不应手工赋值 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 更新时间：插入与更新时均自动填充 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除标记：0 未删除、1 已删除，查询由 MyBatis-Plus 自动过滤 */
    @TableLogic
    private Integer deleted;
}
