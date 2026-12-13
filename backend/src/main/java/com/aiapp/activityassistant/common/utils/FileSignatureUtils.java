package com.aiapp.activityassistant.common.utils;

/**
 * 文件真实类型校验：按文件头魔数判断内容是否与扩展名声明一致。
 *
 * 仅覆盖常见二进制类型的固定签名；文本类（txt/md/csv）与未列入的音视频
 * （mp4/mov/webm/ogg/mp3/m4a/wav）不做魔数校验，仍由扩展名白名单约束。
 */
public final class FileSignatureUtils {

    private FileSignatureUtils() {
    }

    /**
     * 判断文件头是否与扩展名声明的类型一致。
     *
     * @param ext 小写扩展名
     * @param head 文件头若干字节，为空表示未读取到内容（不做拦截，交由其他校验处理）
     * @return true 表示类型一致或该扩展名不做魔数校验
     */
    public static boolean matches(String ext, byte[] head) {
        if (ext == null) {
            return true;
        }
        if (head == null || head.length == 0) {
            return true;
        }
        return switch (ext.toLowerCase()) {
            // JPEG：FF D8 FF
            case "jpg", "jpeg" -> startsWith(head, 0, 0xFF, 0xD8, 0xFF);
            // PNG：89 50 4E 47
            case "png" -> startsWith(head, 0, 0x89, 0x50, 0x4E, 0x47);
            // GIF：GIF8
            case "gif" -> startsWith(head, 0, 0x47, 0x49, 0x46, 0x38);
            // WebP：RIFF....WEBP
            case "webp" -> startsWith(head, 0, 0x52, 0x49, 0x46, 0x46)
                    && startsWith(head, 8, 0x57, 0x45, 0x42, 0x50);
            // PDF：%PDF
            case "pdf" -> startsWith(head, 0, 0x25, 0x50, 0x44, 0x46);
            // OOXML 与普通 zip：PK 03 04
            case "zip", "docx", "xlsx", "pptx" -> startsWith(head, 0, 0x50, 0x4B, 0x03, 0x04);
            // Office 97-2003 复合文档：D0 CF 11 E0
            case "doc", "xls", "ppt" -> startsWith(head, 0, 0xD0, 0xCF, 0x11, 0xE0);
            default -> true;
        };
    }

    private static boolean startsWith(byte[] data, int offset, int... expected) {
        if (data.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((data[offset + i] & 0xFF) != (expected[i] & 0xFF)) {
                return false;
            }
        }
        return true;
    }
}
