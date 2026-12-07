package com.aiapp.activityassistant.common.enums;

/**
 * 活动属性标签：创建活动时由发起人必选，发布后报名问卷页展示，并作为推荐算法的兴趣维度。
 *
 * <p>枚举名与 code 解耦（如 {@code PUBLIC_WELFARE} 对应 {@code public_welfare}），
 * 数据库只存 code，前端展示 label；新增标签需同步推荐侧的维度配置。</p>
 */
public enum ActivityTag {

    /** 运动类活动 */
    SPORTS("sports", "运动"),
    /** 艺术类活动 */
    ART("art", "艺术"),
    /** 学术类活动 */
    ACADEMIC("academic", "学术"),
    /** 公益类活动 */
    PUBLIC_WELFARE("public_welfare", "公益"),
    /** 社交类活动 */
    SOCIAL("social", "社交"),
    /** 娱乐类活动 */
    ENTERTAINMENT("entertainment", "娱乐"),
    /** 其他：不属于以上分类时的兜底选项 */
    OTHER("other", "其他");

    /** 存库编码：写入 activity.tag */
    private final String code;
    /** 展示名称：前端下拉与详情页文案 */
    private final String label;

    ActivityTag(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** 获取存库编码 */
    public String getCode() {
        return code;
    }

    /** 获取展示名称 */
    public String getLabel() {
        return label;
    }

    /**
     * 编码是否合法（空值不合法，标签为必选项）
     */
    public static boolean isValid(String code) {
        if (code == null) {
            return false;
        }
        for (ActivityTag tag : values()) {
            if (tag.code.equals(code)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 编码转中文名，未知编码返回空串（兼容历史活动未打标签的数据）
     */
    public static String labelOf(String code) {
        for (ActivityTag tag : values()) {
            if (tag.code.equals(code)) {
                return tag.label;
            }
        }
        return "";
    }
}
