# 后端镜像：Tomcat 10.1 + JDK 21，直接部署打好的 war
# 说明：war 由 docker-build.ps1 在宿主机用 Maven 构建，镜像只负责运行，
#       这样镜像里不需要 Maven 和依赖缓存，体积小、构建快、也不受容器内网络影响。
FROM hub.rat.dev/library/tomcat:10.1-jdk21-temurin

# 清掉 Tomcat 自带的示例应用，避免根路径被 ROOT 示例占用
RUN rm -rf /usr/local/tomcat/webapps/*

# 部署为 api.war：外部 Tomcat 以 war 名作为 context-path，
# 这样接口统一在 /api 下，与 Nginx 的 /api/ 反向代理、前端请求前缀一致。
# 注意：war 部署到外部 Tomcat 时 server.servlet.context-path 不再生效，必须靠 war 名决定前缀。
COPY target/api.war /usr/local/tomcat/webapps/api.war

# 上传目录：与 Nginx 中转、docker-compose 的数据卷保持一致
ENV UPLOAD_DIR=/opt/activity/uploads
RUN mkdir -p /opt/activity/uploads

# 时区与编码固定，避免容器默认 UTC 导致日志和业务时间差 8 小时
ENV TZ=Asia/Shanghai
ENV CATALINA_OPTS="-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -Xms512m -Xmx1024m"

EXPOSE 8080

# 健康检查用 bash 的 /dev/tcp 探测端口，Tomcat 镜像自带 bash，无需额外装 curl
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=10 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080'
