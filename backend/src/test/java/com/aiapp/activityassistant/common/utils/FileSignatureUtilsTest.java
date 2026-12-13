package com.aiapp.activityassistant.common.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：上传文件魔数校验。
 *
 * <p>重点覆盖「扩展名与真实文件头不一致」的伪造场景，以及不参与校验的类型直通。</p>
 */
class FileSignatureUtilsTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] GIF = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61};
    private static final byte[] WEBP = {0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00,
            0x57, 0x45, 0x42, 0x50};
    private static final byte[] PDF = {0x25, 0x50, 0x44, 0x46, 0x2D, 0x31};
    private static final byte[] ZIP = {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00};
    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1};

    @Test
    @DisplayName("常见二进制类型的真实文件头通过校验")
    void acceptsMatchingMagicNumber() {
        assertTrue(FileSignatureUtils.matches("jpg", JPEG));
        assertTrue(FileSignatureUtils.matches("jpeg", JPEG));
        assertTrue(FileSignatureUtils.matches("png", PNG));
        assertTrue(FileSignatureUtils.matches("gif", GIF));
        assertTrue(FileSignatureUtils.matches("webp", WEBP));
        assertTrue(FileSignatureUtils.matches("pdf", PDF));
        assertTrue(FileSignatureUtils.matches("zip", ZIP));
        assertTrue(FileSignatureUtils.matches("docx", ZIP));
        assertTrue(FileSignatureUtils.matches("doc", OLE));
    }

    @Test
    @DisplayName("扩展名声明为图片但内容不是图片时拦截")
    void rejectsFakeImage() {
        assertFalse(FileSignatureUtils.matches("png", JPEG));
        assertFalse(FileSignatureUtils.matches("jpg", PNG));
        assertFalse(FileSignatureUtils.matches("gif", PDF));
        assertFalse(FileSignatureUtils.matches("webp", PNG));
    }

    @Test
    @DisplayName("伪装成 Office 文档的可执行文件拦截")
    void rejectsFakeDocument() {
        assertFalse(FileSignatureUtils.matches("docx", OLE));
        assertFalse(FileSignatureUtils.matches("doc", ZIP));
        assertFalse(FileSignatureUtils.matches("pdf", ZIP));
    }

    @Test
    @DisplayName("扩展名大小写不影响判定")
    void ignoresExtensionCase() {
        assertTrue(FileSignatureUtils.matches("PNG", PNG));
        assertFalse(FileSignatureUtils.matches("JPG", PNG));
    }

    @Test
    @DisplayName("未列入的类型、空扩展名与空文件头不做拦截")
    void skipsUnknownTypes() {
        assertTrue(FileSignatureUtils.matches("mp4", new byte[]{0x00, 0x00, 0x00, 0x18}));
        assertTrue(FileSignatureUtils.matches("txt", "hello".getBytes()));
        assertTrue(FileSignatureUtils.matches(null, PNG));
        assertTrue(FileSignatureUtils.matches("png", null));
        assertTrue(FileSignatureUtils.matches("png", new byte[0]));
    }

    @Test
    @DisplayName("文件头字节数不足时不越界，按不一致处理")
    void handlesShortHead() {
        assertFalse(FileSignatureUtils.matches("png", new byte[]{(byte) 0x89, 0x50}));
        // WebP 需要读到偏移 8 处的四个字节，仅前 4 字节满足 RIFF 时判定失败
        assertFalse(FileSignatureUtils.matches("webp", new byte[]{0x52, 0x49, 0x46, 0x46}));
    }
}
