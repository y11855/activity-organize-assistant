package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.ChunkInitDTO;
import com.aiapp.activityassistant.entity.ActivityFile;
import com.aiapp.activityassistant.service.FileDownloadService;
import com.aiapp.activityassistant.service.FileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：文件控制器上传、分片、下载与打包接口。
 */
@ExtendWith(MockitoExtension.class)
class FileControllerTest {

    @Mock
    private FileService fileService;
    @Mock
    private FileDownloadService fileDownloadService;

    private FileController controller;

    @BeforeEach
    void setUp() {
        controller = new FileController(fileService, fileDownloadService);
    }

    @Test
    @DisplayName("上传、分片、列表与删除接口委托 FileService")
    void fileEndpointsDelegate() throws Exception {
        ChunkInitDTO dto = new ChunkInitDTO();
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[]{1});
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.upload(10L, "name", "desc", file);
        controller.initChunk(dto);
        controller.chunkStatus("upload-1");
        controller.uploadChunk("upload-1", 0, "sha", file);
        controller.merge("upload-1");
        controller.list(10L);
        controller.delete(1L);

        verify(fileService).upload(10L, "name", "desc", file);
        verify(fileService).initChunk(dto);
        verify(fileService).chunkStatus("upload-1");
        verify(fileService).uploadChunk("upload-1", 0, "sha", file);
        verify(fileService).merge("upload-1");
        verify(fileService).listByActivity(10L);
        verify(fileService).delete(1L);
    }

    @Test
    @DisplayName("下载接口复用文件访问校验，打包接口输出 zip")
    void downloadEndpoints() throws Exception {
        ActivityFile file = new ActivityFile();
        when(fileService.requireFile(1L)).thenReturn(file);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.download(1L, request, response);

        verify(fileDownloadService).writeFile(file, request, response);

        List<ActivityFile> files = List.of(file);
        when(fileService.listEntitiesByActivity(10L)).thenReturn(files);
        controller.downloadPackage(10L, response);
        verify(fileDownloadService).writeZip("活动资料.zip", files, response);
    }

    @Test
    @DisplayName("活动没有文件时打包下载返回 NOT_FOUND")
    void emptyPackageIsRejected() {
        when(fileService.listEntitiesByActivity(10L)).thenReturn(List.of());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> controller.downloadPackage(10L, new MockHttpServletResponse()));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }
}
