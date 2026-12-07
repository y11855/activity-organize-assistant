package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.entity.ActivityFile;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;

/**
 * 业务接口：文件下载领域的能力定义，支持 HTTP Range 断点续传与多文件流式打包。
 *
 * <p>下载直接写响应流，不把整个文件读入内存，因此大文件与并发打包场景下内存占用可控。</p>
 */
public interface FileDownloadService {

    /**
     * 支持 Range 的文件下载，返回 200 / 206 / 304 / 416。
     *
     * @throws IOException 响应流写出失败时抛出
     */
    void writeFile(ActivityFile file, HttpServletRequest request, HttpServletResponse response) throws IOException;

    /**
     * 边压缩边输出，不产生临时文件，适合多人同时打包下载。
     *
     * @throws IOException 响应流写出失败时抛出
     */
    void writeZip(String zipName, List<ActivityFile> files, HttpServletResponse response) throws IOException;
}
