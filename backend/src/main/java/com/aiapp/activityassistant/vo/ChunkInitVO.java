package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 响应 VO：分片上传会话的展示数据结构
 */
@Data
@AllArgsConstructor
@Schema(description = "分片上传会话")
public class ChunkInitVO {

    @Schema(description = "上传会话 ID，后续上传/查询/合并都使用它")
    private String uploadId;

    @Schema(description = "服务端规定的分片大小（字节）")
    private Long chunkSize;

    @Schema(description = "总分片数")
    private Integer totalChunks;

    @Schema(description = "是否命中秒传：true 时客户端无需上传任何分片")
    private Boolean instant;

    @Schema(description = "秒传命中的已有文件记录 ID；未命中为空")
    private Long fileId;
}
