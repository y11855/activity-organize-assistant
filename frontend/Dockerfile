# 前端镜像：Nginx 提供静态资源，同时把 /api 反向代理到后端容器
# 说明：dist 由 docker-build.ps1 在宿主机构建，镜像只做静态托管，
#       避免在容器里装 Node 和依赖，镜像从几百 MB 降到几十 MB。
FROM hub.rat.dev/library/nginx:1.27-alpine

# 清掉官方镜像自带的默认首页
RUN rm -rf /usr/share/nginx/html/*

COPY dist/ /usr/share/nginx/html/
COPY nginx.docker.conf /etc/nginx/conf.d/default.conf

ENV TZ=Asia/Shanghai
EXPOSE 80

HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1
