package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.ChunkInitDTO;
import com.aiapp.activityassistant.entity.ActivityFile;
import com.aiapp.activityassistant.service.FileDownloadService;
import com.aiapp.activityassistant.service.FileService;
import com.aiapp.activityassistant.vo.ActivityFileVO;
import com.aiapp.activityassistant.vo.ChunkInitVO;
import com.aiapp.activityassistant.vo.ChunkStatusVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * Spring Web 控制器：文件传输，小文件直传 / 大文件分片上传（含断点续传、分片校验）/ Range 下载 / 打包下载。
 *
 * <p>要求 {@code activity:view} 权限。传输策略按文件大小分流：不超过 5MB 走一次性直传，
 * 更大文件走「初始化 → 逐片上传 → 合并」三步，分片带 SHA-256 校验以支持断点续传；
 * 下载类接口直接写响应流，不经过统一响应体包装。</p>
 */
@Tag(name = "文件传输")
@RestController
@RequestMapping("/files")
@RequiredArgsConstructor
@RequiresPermissions("activity:view")
public class FileController {

    private final FileService fileService;
    private final FileDownloadService fileDownloadService;

    /**
     * 上传单个小文件。
     *
     * <p>适用于 5MB 以内的文件；携带 {@code activityId} 时作为活动资料归档，
     * 不携带则视为临时文件（如问卷封面），其清理策略由存储层决定。</p>
     *
     * @param activityId 所属活动主键，可为空
     * @param name 展示名称，可为空
     * @param description 文件说明，可为空
     * @param file 上传的文件内容
     * @return 上传结果，含文件主键与访问地址
     */
    @Operation(summary = "上传单个小文件（≤5MB）；传活动资料时带 activityId，问卷封面等临时图片可不带")
    @PostMapping("/upload")
    public Result<FileUploadVO> upload(@RequestParam(required = false) Long activityId,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String description,
            @RequestParam("file") MultipartFile file) {
        return Result.success(fileService.upload(activityId, name, description, file));
    }

    /**
     * 初始化分片上传。
     *
     * <p>登记文件元信息后返回上传标识、建议分片大小与总分片数，客户端据此切分文件；
     * 上传标识是后续分片上传与合并的唯一凭据。</p>
     *
     * @param dto 文件元信息
     * @return 分片上传初始化结果
     */
    @Operation(summary = "初始化分片上传，返回 uploadId / 分片大小 / 总分片数")
    @PostMapping("/chunks")
    public Result<ChunkInitVO> initChunk(@Valid @RequestBody ChunkInitDTO dto) {
        return Result.success(fileService.initChunk(dto));
    }

    /**
     * 查询已上传的分片状态。
     *
     * <p>断点续传的核心接口：客户端对比本地分片索引与已上传索引，只补传缺失部分，
     * 避免整文件重传。</p>
     *
     * @param uploadId 分片上传标识
     * @return 分片状态，含已上传分片索引
     */
    @Operation(summary = "查询已上传分片（断点续传：客户端只需补传缺失分片）")
    @GetMapping("/chunks/{uploadId}")
    public Result<ChunkStatusVO> chunkStatus(@PathVariable String uploadId) {
        return Result.success(fileService.chunkStatus(uploadId));
    }

    /**
     * 上传单个分片。
     *
     * <p>服务端对分片内容做 SHA-256 校验，与客户端声明值不一致时拒绝入库并要求重传该片；
     * 同一分片索引可重复上传，以最后一次校验通过的内容为准。</p>
     *
     * @param uploadId 分片上传标识
     * @param index 分片索引
     * @param sha256 客户端计算的该分片摘要
     * @param chunk 分片内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "上传单个分片（服务端校验 SHA-256，不通过则要求重传该片）")
    @PutMapping("/chunks/{uploadId}/{index}")
    public Result<Void> uploadChunk(@PathVariable String uploadId, @PathVariable int index,
            @RequestParam("sha256") String sha256,
            @RequestParam("chunk") MultipartFile chunk) {
        fileService.uploadChunk(uploadId, index, sha256, chunk);
        return Result.success();
    }

    /**
     * 合并分片为完整文件。
     *
     * <p>合并前校验分片齐全与整体完整性，成功后生成正式文件记录并返回访问信息；
     * 分片缺失时合并失败，客户端需先补传再重试。</p>
     *
     * @param uploadId 分片上传标识
     * @return 合并后的文件信息
     */
    @Operation(summary = "合并分片（服务端校验完整性并生成文件记录）")
    @PostMapping("/chunks/{uploadId}/merge")
    public Result<ActivityFileVO> merge(@PathVariable String uploadId) {
        return Result.success(fileService.merge(uploadId));
    }

    /**
     * 查询指定活动的资料文件列表。
     *
     * <p>用于活动资料面板展示，不分页；临时文件不属于任何活动，不会出现在结果中。</p>
     *
     * @param activityId 活动主键
     * @return 文件视图对象列表
     */
    @Operation(summary = "活动资料列表")
    @GetMapping
    public Result<List<ActivityFileVO>> list(@RequestParam Long activityId) {
        return Result.success(fileService.listByActivity(activityId));
    }

    /**
     * 下载文件。
     *
     * <p>支持 HTTP Range 请求，浏览器可直接拖动进度条续传；直接写入响应流，
     * 不做统一响应体包装，异常时由全局异常处理转换为错误响应。</p>
     *
     * @param id 文件主键
     * @param request 原始请求，用于读取 Range 头
     * @param response 响应对象，用于写入文件流
     * @throws IOException 写响应流失败时抛出
     */
    @Operation(summary = "下载文件（支持 Range 断点续传）")
    @GetMapping("/{id}/download")
    public void download(@PathVariable Long id, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        fileDownloadService.writeFile(fileService.requireFile(id), request, response);
    }

    /**
     * 一键打包下载活动的全部资料。
     *
     * <p>边压缩边输出，不在服务端生成临时压缩包，因此无需清理磁盘残留；
     * 活动下无资料时抛出业务异常而非返回空包。</p>
     *
     * @param activityId 活动主键
     * @param response 响应对象，用于写入压缩流
     * @throws IOException 写响应流失败时抛出
     */
    @Operation(summary = "一键打包下载活动资料（边压缩边输出）")
    @GetMapping("/package")
    public void downloadPackage(@RequestParam Long activityId, HttpServletResponse response) throws IOException {
        List<ActivityFile> files = fileService.listEntitiesByActivity(activityId);
        if (files.isEmpty()) {
            throw new BusinessException(ResultCode.NOT_FOUND, "暂无可打包的资料");
        }
        fileDownloadService.writeZip("活动资料.zip", files, response);
    }

    /**
     * 删除资料文件。
     *
     * <p>同时清理文件记录与存储实体，删除后不可恢复；仅文件所属活动的发起人可操作。</p>
     *
     * @param id 文件主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "删除资料文件")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        fileService.delete(id);
        return Result.success();
    }
}
