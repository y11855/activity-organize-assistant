# 一键构建并导出镜像
# 用法：powershell -ExecutionPolicy Bypass -File .\docker-build.ps1
# 产出：dist-images\activity-assistant-images.tar（含 4 个镜像，可离线分发）

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Definition
Set-Location $root

function Step($msg) { Write-Host "`n==== $msg ====" -ForegroundColor Cyan }

# 1. 环境检查
Step "检查 Docker"
docker version --format "Docker 服务端 {{.Server.Version}}" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Docker 未启动或不可用" }

if (-not (Test-Path "$root\.env")) {
    throw "缺少 .env，请先复制 .env.example 为 .env 并填写 JASYPT_ENCRYPTOR_PASSWORD"
}

# 2. 构建后端 war
Step "构建后端 war"
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot"
Push-Location "$root\backend"
& "D:\apache-maven-3.9.16-bin\apache-maven-3.9.16\bin\mvn.cmd" -B -DskipTests clean package
if ($LASTEXITCODE -ne 0) { Pop-Location; throw "后端构建失败" }
Pop-Location
if (-not (Test-Path "$root\backend\target\api.war")) { throw "未生成 target\api.war" }

# 3. 构建前端 dist
Step "构建前端 dist"
Push-Location "$root\frontend"
if (-not (Test-Path "node_modules")) { npm install --legacy-peer-deps }
npm run build
if ($LASTEXITCODE -ne 0) { Pop-Location; throw "前端构建失败" }
Pop-Location
if (-not (Test-Path "$root\frontend\dist\index.html")) { throw "未生成 frontend\dist" }

# 4. 构建镜像
Step "构建镜像"
# 强制使用经典构建器：buildx 会联网校验基础镜像元数据，走镜像源时会 TLS 超时
$env:DOCKER_BUILDKIT = "0"
docker compose build
if ($LASTEXITCODE -ne 0) { throw "镜像构建失败" }

# 5. 导出镜像包
Step "导出镜像到 tar"
New-Item -ItemType Directory -Force -Path "$root\dist-images" | Out-Null
# 必须导出 compose 里引用的完整 tag，接收方 load 后 compose 才能直接命中本地镜像
docker save -o "$root\dist-images\activity-assistant-images.tar" `
    aa-backend:1.0.0 aa-web:1.0.0 `
    hub.rat.dev/library/mysql:8.0 hub.rat.dev/library/redis:7-alpine
if ($LASTEXITCODE -ne 0) { throw "镜像导出失败" }

$tar = Get-Item "$root\dist-images\activity-assistant-images.tar"
Write-Host ("`n完成：{0} （{1:N1} MB）" -f $tar.FullName, ($tar.Length / 1MB)) -ForegroundColor Green
Write-Host "接收方执行：docker load -i activity-assistant-images.tar 然后 docker compose up -d" -ForegroundColor Yellow
