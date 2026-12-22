# 一键启动：检查 .env -> 缺镜像时从 tar 导入 -> 拉起 7 个容器 -> 等待 Nginx 与两个后端就绪
# 用法：powershell -ExecutionPolicy Bypass -File .\start-docker.ps1          （保留现有数据）
#       powershell -ExecutionPolicy Bypass -File .\start-docker.ps1 -Clean   （清空数据卷，模拟干净环境）
# 或直接双击 start-docker.bat；镜像与 tar 由 docker-build.ps1 在构建机产出

param([switch]$Clean)

# 用 Continue 而不是 Stop：docker 把正常进度和「镜像不存在」都写到 stderr，
# PowerShell 5.1 在 Stop 模式下会把它当成致命错误直接中断脚本，导致干净机器首次运行失败。
# 下面所有 docker 调用都显式检查 $LASTEXITCODE，出错仍会给出明确提示。
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $MyInvocation.MyCommand.Definition
Set-Location $root

function Step($msg) { Write-Host "`n==== $msg ====" -ForegroundColor Cyan }

# 1. 环境检查
Step "检查 Docker"
docker version --format "Docker 服务端 {{.Server.Version}}" 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Docker 未启动或不可用，请先打开 Docker Desktop，等鲸鱼图标变绿后重新双击" -ForegroundColor Red
    exit 1
}

# 2. .env：缺失时从模板生成，生成后必须填写才能启动
if (-not (Test-Path "$root\.env")) {
    Copy-Item "$root\.env.example" "$root\.env"
    Write-Host "[ERROR] 已生成 .env，请先填写 JASYPT_ENCRYPTOR_PASSWORD 等配置后重新运行" -ForegroundColor Red
    exit 1
}

# 解析 .env（去 BOM、跳过注释行、去掉值两侧引号）
$envMap = @{}
foreach ($line in Get-Content "$root\.env") {
    $line = $line.TrimStart([char]0xFEFF).Trim()
    if (-not $line -or $line.StartsWith("#") -or -not $line.Contains("=")) { continue }
    $i = $line.IndexOf("=")
    $envMap[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim().Trim('"', "'")
}

# 容器内实际生效的值：shell 环境变量优先于 .env，与 compose 插值规则一致
function Get-Setting($name) {
    $v = [Environment]::GetEnvironmentVariable($name)
    if ([string]::IsNullOrWhiteSpace($v)) { $v = $envMap[$name] }
    return $v
}

# 3. 启动必需的配置检查
$required = @{
    "JASYPT_ENCRYPTOR_PASSWORD" = "解密配置密文的主密钥，必填"
    "MYSQL_ROOT_PASSWORD"       = "数据库 root 密码，容器与后端共用"
}
foreach ($key in $required.Keys) {
    if ([string]::IsNullOrWhiteSpace((Get-Setting $key))) {
        throw ".env 中的 $key 未填写：$($required[$key])"
    }
}

# 4. 登录加密共享密钥：两个后端实例必须用同一把 RSA 私钥，缺失时自动生成并写回 .env
if ([string]::IsNullOrWhiteSpace((Get-Setting "LOGIN_RSA_KEY"))) {
    $b64 = $null
    $openssl = Get-Command openssl -ErrorAction SilentlyContinue
    if ($openssl) {
        # 先生成 PEM 私钥，再转成后端需要的 PKCS#8 DER，最后 Base64 写入 .env
        $pemFile = Join-Path $env:TEMP "aa-login-rsa.pem"
        $derFile = Join-Path $env:TEMP "aa-login-rsa.der"
        & $openssl.Source genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out $pemFile 2>&1 | Out-Null
        & $openssl.Source pkcs8 -topk8 -nocrypt -in $pemFile -outform DER -out $derFile 2>&1 | Out-Null
        if ((Test-Path $derFile) -and $LASTEXITCODE -eq 0) {
            $b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($derFile))
        }
        Remove-Item $pemFile, $derFile -Force -ErrorAction SilentlyContinue
    }
    if (-not $b64) {
        # 没有 openssl 时退回 Windows 自带的 ssh-keygen（Win10/11 默认安装 OpenSSH 客户端），
        # 直接把私钥转成 PKCS#8 PEM，后端两种格式都能识别
        $sshKeygen = Get-Command ssh-keygen -ErrorAction SilentlyContinue
        if ($sshKeygen) {
            $pemFile = Join-Path $env:TEMP "aa-login-rsa.pem"
            Remove-Item $pemFile, "$pemFile.pub" -Force -ErrorAction SilentlyContinue
            & $sshKeygen.Source -t rsa -b 2048 -m PEM -N '""' -q -f $pemFile 2>&1 | Out-Null
            if ($LASTEXITCODE -eq 0) {
                & $sshKeygen.Source -p -m PKCS8 -P '""' -N '""' -f $pemFile 2>&1 | Out-Null
                $pem = Get-Content $pemFile -Raw -ErrorAction SilentlyContinue
                if ($pem -and $pem.Contains("BEGIN PRIVATE KEY")) {
                    $b64 = ($pem -replace "-----BEGIN PRIVATE KEY-----", "" -replace "-----END PRIVATE KEY-----", "" -replace "\s", "")
                }
            }
            Remove-Item $pemFile, "$pemFile.pub" -Force -ErrorAction SilentlyContinue
        }
    }
    if ($b64) {
        Add-Content "$root\.env" "`nLOGIN_RSA_KEY=$b64"
        $envMap["LOGIN_RSA_KEY"] = $b64
        Write-Host "[INFO] 已生成登录加密共享密钥并写入 .env，两个后端实例共用" -ForegroundColor Green
    } else {
        Write-Host "[WARN] 未找到 openssl / ssh-keygen，无法自动生成 LOGIN_RSA_KEY" -ForegroundColor Yellow
        Write-Host "       影响：两个后端实例各用各的密钥，登录有一半概率失败" -ForegroundColor Yellow
        Write-Host "       处理：装 Git for Windows（自带 openssl）后重新运行本脚本即可" -ForegroundColor Yellow
    }
}

# 5. 可选功能检查：缺失只影响对应功能，不阻断启动
if ([string]::IsNullOrWhiteSpace((Get-Setting "DASHSCOPE_API_KEY"))) {
    Write-Host "[WARN] 未配置 DASHSCOPE_API_KEY，AI 生成活动策划/复盘将不可用" -ForegroundColor Yellow
}
if ([string]::IsNullOrWhiteSpace((Get-Setting "MAIL_USERNAME")) -or
    [string]::IsNullOrWhiteSpace((Get-Setting "MAIL_PASSWORD"))) {
    Write-Host "[WARN] 未配置 MAIL_USERNAME / MAIL_PASSWORD，邮箱验证码登录将不可用" -ForegroundColor Yellow
}

# 6. 干净环境：清掉容器与数据卷，MySQL 会在启动时重新执行 init.sql
if ($Clean) {
    Step "清理旧容器与数据卷"
    docker compose down -v --remove-orphans
    Write-Host "[INFO] 数据卷已清空，本次启动会重新建库建表并写入种子数据" -ForegroundColor Yellow
}

# 7. 缺镜像时从离线包导入，接收方只需这一步就能脱离网络运行
$images = @("aa-backend:1.0.0", "aa-web:1.0.0",
    "hub.rat.dev/library/mysql:8.0", "hub.rat.dev/library/redis:7-alpine",
    "docker.elastic.co/elasticsearch/elasticsearch:8.13.4", "apache/kafka:3.7.1")
# 用 docker images 的输出来比对，而不是逐个 docker image inspect：
# 后者在镜像不存在时会把错误写到 stderr，旧版脚本因此直接中断（干净机器首次运行的失败原因）
$present = @(docker images --format "{{.Repository}}:{{.Tag}}" 2>&1)
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] 读取本地镜像失败，请确认 Docker Desktop 已完全启动" -ForegroundColor Red
    exit 1
}
$missingImages = @($images | Where-Object { $present -notcontains $_ })
if ($missingImages.Count -gt 0) {
    $tar = "$root\dist-images\activity-assistant-images.tar"
    if (-not (Test-Path $tar)) {
        Write-Host "[ERROR] 缺少镜像（$($missingImages -join ', ')），且未找到 $tar" -ForegroundColor Red
        Write-Host "        请确认压缩包已完整解压，镜像包要和本脚本放在同一层目录" -ForegroundColor Red
        exit 1
    }
    Step "导入镜像（首次约 1-3 分钟，请勿关闭窗口）"
    docker load -i $tar 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[ERROR] 镜像导入失败，可能是磁盘空间不足或镜像包损坏" -ForegroundColor Red
        exit 1
    }
    Write-Host "[INFO] 镜像导入完成" -ForegroundColor Green
}

# 8. 启动容器：--remove-orphans 会清掉旧版本留下的单实例后端容器
Step "启动容器"
docker compose up -d --remove-orphans
if ($LASTEXITCODE -ne 0) { throw "容器启动失败，执行 docker compose logs 查看原因" }

# 9. 等待 Nginx 可访问（MySQL 初始化、ES 与 Kafka 启动、两个后端启动，首次约需 2-4 分钟）
Step "等待服务就绪"
$webPort = Get-Setting "WEB_PORT"
if ([string]::IsNullOrWhiteSpace($webPort)) { $webPort = "8088" }
$url = "http://localhost:$webPort"
$ready = $false
for ($i = 1; $i -le 150; $i++) {
    $status = 0
    try { $status = (Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 3).StatusCode } catch { }
    if ($status -eq 200) { $ready = $true; break }
    Start-Sleep -Seconds 3
}

# 10. 输出容器状态与访问信息
Step "容器状态"
docker compose ps
if (-not $ready) {
    Write-Host "`n[WARN] 等待 5 分钟仍未就绪，执行 docker compose logs backend-1 查看后端日志" -ForegroundColor Yellow
    exit 1
}

Write-Host "`n完成：浏览器访问 $url    默认账号 admin / 123456" -ForegroundColor Green
Write-Host "负载均衡自检：curl -s -D- -o /dev/null $url/api/doc.html | findstr X-Backend（多次执行会交替返回后端实例）" -ForegroundColor Green
