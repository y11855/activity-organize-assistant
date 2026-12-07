package com.aiapp.activityassistant.common.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 统一分页查询参数。
 *
 * <p>用于跨活动的「我的 xxx」列表；按活动限定的子资源列表保持返回数组，不做分页。</p>
 */
@Data
public class PageQuery {

    /** 每页最大条数，避免一次拉取过多数据 */
    private static final long MAX_SIZE = 100L;

    @Schema(description = "页码，从 1 开始", defaultValue = "1")
    private Long page = 1L;

    @Schema(description = "每页条数，默认 10，上限 100", defaultValue = "10")
    private Long size = 10L;

    /**
     * 页码兜底：空值或非法值统一按第 1 页处理。
     *
     * <p>重写 Lombok 生成的 getter，保证控制器拿到的一定是合法页码，无需逐个接口校验。</p>
     */
    public Long getPage() {
        return page == null || page < 1 ? 1L : page;
    }

    /**
     * 每页条数兜底：非法值回退为 10，超过上限按 {@link #MAX_SIZE} 裁剪。
     *
     * <p>上限限制可防止前端传入超大 size 一次性拖库。</p>
     */
    public Long getSize() {
        if (size == null || size < 1) {
            return 10L;
        }
        return Math.min(size, MAX_SIZE);
    }
}
