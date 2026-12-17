package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.entity.ActivityFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：文件下载的 ETag、Range 断点续传、越权路径与 zip 打包。
 */
class FileDownloadServiceImplTest {

    private static final String CONTENT = "hello world";

    @TempDir
    Path tempDir;

    private FileDownloadServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new FileDownloadServiceImpl();
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
    }

    @Test
    @DisplayName("普通下载返回 200、ETag、Content-Disposition 与完整内容")
    void writeFileReturnsFullContent() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "测试.txt", "abc123");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(200, response.getStatus());
        assertEquals("bytes", response.getHeader("Accept-Ranges"));
        assertEquals("\"abc123\"", response.getHeader("ETag"));
        assertEquals(CONTENT.length(), response.getContentLength());
        assertArrayEquals(CONTENT.getBytes(StandardCharsets.UTF_8), response.getContentAsByteArray());
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment; filename*=UTF-8''"));
        assertTrue(response.getHeader("Content-Disposition").contains("%E6%B5%8B%E8%AF%95"));
    }

    @Test
    @DisplayName("If-None-Match 命中时返回 304")
    void notModifiedReturns304() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "etag-value");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("If-None-Match", "\"etag-value\"");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(304, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    @DisplayName("Range: bytes=2-5 返回 206 与正确片段")
    void rangeRequestReturnsPartialContent() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "abc");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("Range", "bytes=2-5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(206, response.getStatus());
        assertEquals("bytes 2-5/11", response.getHeader("Content-Range"));
        assertEquals(4, response.getContentLength());
        assertEquals("llo ", new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Range: bytes=-3 返回最后 3 个字节")
    void suffixRangeReturnsTail() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "abc");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("Range", "bytes=-3");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(206, response.getStatus());
        assertEquals("bytes 8-10/11", response.getHeader("Content-Range"));
        assertEquals("rld", new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Range 起点越界返回 416")
    void rangeOutOfBoundsReturns416() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "abc");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("Range", "bytes=20-");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(416, response.getStatus());
        assertEquals("bytes */11", response.getHeader("Content-Range"));
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    @DisplayName("磁盘文件缺失返回 NOT_FOUND，路径穿越返回 FORBIDDEN")
    void missingFileAndTraversalAreRejected() {
        ActivityFile missing = file("missing.txt", "missing.txt", "abc");
        BusinessException notFound = assertThrows(BusinessException.class,
                () -> service.writeFile(missing, new MockHttpServletRequest(), new MockHttpServletResponse()));
        assertEquals(ResultCode.NOT_FOUND.getCode(), notFound.getCode());

        ActivityFile traversal = file("../secret.txt", "secret.txt", "abc");
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> service.writeFile(traversal, new MockHttpServletRequest(), new MockHttpServletResponse()));
        assertEquals(ResultCode.FORBIDDEN.getCode(), forbidden.getCode());
    }

    @Test
    @DisplayName("打包下载跳过缺失文件，并为重名文件追加序号")
    void writeZipSkipsMissingAndRenamesDuplicates() throws IOException {
        Files.writeString(tempDir.resolve("a.txt"), "A", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("b.txt"), "B", StandardCharsets.UTF_8);
        List<ActivityFile> files = List.of(
                file("a.txt", "同名.txt", "a"),
                file("a.txt", "同名.txt", "a"),
                file("missing.txt", "缺失.txt", "missing"),
                file("b.txt", "另一个.txt", "b"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeZip("打包.zip", files, response);

        assertEquals("application/zip", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").contains("filename*=UTF-8''"));
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(response.getContentAsByteArray()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
                zip.closeEntry();
            }
        }
        assertEquals(List.of("同名.txt", "同名(2).txt", "另一个.txt"), names);
        assertFalse(names.contains("缺失.txt"));
    }

    @Test
    @DisplayName("非法 Range 会退化为全量 206 响应")
    void malformedRangeReturnsFullContent() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "abc");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("Range", "bytes=abc-def");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(206, response.getStatus());
        assertEquals("bytes 0-10/11", response.getHeader("Content-Range"));
        assertArrayEquals(CONTENT.getBytes(StandardCharsets.UTF_8), response.getContentAsByteArray());
    }

    @Test
    @DisplayName("没有 SHA-256 时不返回 ETag")
    void fileWithoutShaHasNoEtag() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", null);

        MockHttpServletResponse response = new MockHttpServletResponse();
        service.writeFile(file, new MockHttpServletRequest("GET", "/api/files/download"), response);

        assertEquals(200, response.getStatus());
        assertNull(response.getHeader("ETag"));
    }

    @Test
    @DisplayName("If-None-Match 不匹配时返回完整内容")
    void etagMismatchReturnsFullContent() throws IOException {
        Files.writeString(tempDir.resolve("test.txt"), CONTENT, StandardCharsets.UTF_8);
        ActivityFile file = file("test.txt", "test.txt", "current");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/download");
        request.addHeader("If-None-Match", "\"stale\"");
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeFile(file, request, response);

        assertEquals(200, response.getStatus());
        assertEquals("\"current\"", response.getHeader("ETag"));
    }

    @Test
    @DisplayName("无扩展名文件重复打包时也能生成唯一名称")
    void zipRenamesDuplicatesWithoutExtension() throws IOException {
        Files.writeString(tempDir.resolve("readme.txt"), "R", StandardCharsets.UTF_8);
        List<ActivityFile> files = List.of(
                file("readme.txt", "README", "a"),
                file("readme.txt", "README", "a"),
                file("readme.txt", "README", "a"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeZip("打包.zip", files, response);

        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(response.getContentAsByteArray()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
                zip.closeEntry();
            }
        }
        assertEquals(List.of("README", "README(2)", "README(3)"), names);
    }

    private ActivityFile file(String storagePath, String name, String sha256) {
        ActivityFile file = new ActivityFile();
        file.setStoragePath(storagePath);
        file.setName(name);
        file.setSha256(sha256);
        return file;
    }
}
