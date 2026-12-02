# M1 可复现 demo：项目 / 变量 / 配置输出 / 解析预览
#
# 前置：Windows + PowerShell 5.1，JDK 17 位于 C:\Program Files\Java\jdk-17，无需 Docker。
# 运行：powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1
#
# 脚本会：
#   1. 在 backend 下后台启动 spring-boot:run（端口 18080，H2 内存库）
#   2. 创建中文名项目「商店 API」，显式 imageName=shop-api
#   3. 写 3 个变量（spring.datasource.password 为敏感值 real-secret）
#   4. 写 2 个配置输出（ENV -> .env，YML -> config/application-prod.yml）
#   5. 调 /preview，打印完整响应与逐文件内容，并断言响应中无敏感明文
#   6. finally 中按端口结束 java 进程，避免残留

$ErrorActionPreference = "Stop"

# 让中文在控制台与管道中按 UTF-8 输出
try {
    [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
    $OutputEncoding = New-Object System.Text.UTF8Encoding($false)
} catch {
    # 某些宿主不支持修改控制台编码，忽略即可
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repoRoot "backend"
$port = 18080
$baseUrl = "http://127.0.0.1:$port"
$secretPlain = "real-secret"

# JDK 17：本机 JAVA_HOME 默认指向 1.8，必须显式覆盖
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
# 32 字节 base64 测试密钥（解码后为 0123456789abcdef0123456789abcdef）
$env:CICD_SECRET_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("m1-demo-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmpDir | Out-Null
$env:CICD_HOME = Join-Path $tmpDir "home"
$stdoutLog = Join-Path $tmpDir "backend-out.log"
$stderrLog = Join-Path $tmpDir "backend-err.log"

$script:launcher = $null
$exitCode = 0

function Write-Utf8File {
    param([string]$Path, [string]$Content)
    [System.IO.File]::WriteAllText($Path, $Content, (New-Object System.Text.UTF8Encoding($false)))
}

function Read-Utf8File {
    param([string]$Path)
    return [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [string]$BodyFile
    )
    $responseFile = Join-Path $tmpDir ([guid]::NewGuid().ToString("N") + ".resp")
    $curlArgs = @(
        "-s",
        "-X", $Method,
        "-H", "Content-Type: application/json",
        "-o", $responseFile,
        "-w", "%{http_code}"
    )
    if ($BodyFile) {
        $curlArgs += @("--data-binary", "@$BodyFile")
    }
    $curlArgs += ($baseUrl + $Path)

    $code = (& curl.exe @curlArgs) -join ""
    $text = ""
    if (Test-Path $responseFile) {
        $text = Read-Utf8File $responseFile
    }
    if ($code -ne "200" -and $code -ne "201") {
        throw "$Method $Path 失败：HTTP $code`n$text"
    }
    return [pscustomobject]@{
        Code = $code
        Text = $text
        Json = ($text | ConvertFrom-Json)
    }
}

function Wait-ForServer {
    param([int]$TimeoutSeconds)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $code = (& curl.exe -s -m 2 -o NUL -w "%{http_code}" "$baseUrl/api/projects") -join ""
        if ($code -eq "200") {
            return $true
        }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Stop-DemoServer {
    # 先按监听端口定位 java 进程
    try {
        $listenerPids = @(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction Stop |
            Select-Object -ExpandProperty OwningProcess -Unique)
    } catch {
        $listenerPids = @()
    }
    foreach ($procId in $listenerPids) {
        Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
    }
    # 再结束 mvnw/cmd 进程树，避免 maven 包装进程残留。
    # 上面的端口击杀可能已让 maven 正常退出，所以这里要容忍进程不存在。
    if ($script:launcher) {
        $previousEap = $ErrorActionPreference
        $ErrorActionPreference = "SilentlyContinue"
        try {
            $script:launcher.Refresh()
            if (-not $script:launcher.HasExited) {
                & taskkill.exe /PID $script:launcher.Id /T /F 2>&1 | Out-Null
            }
        } catch {
            # 进程已退出时忽略
        } finally {
            $ErrorActionPreference = $previousEap
        }
    }
    Start-Sleep -Milliseconds 800

    $remaining = @(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)
    if ($remaining.Count -eq 0) {
        Write-Host "端口 $port 已释放，无残留 java 进程。"
    } else {
        Write-Host "警告：端口 $port 仍被占用（PID: $($remaining.OwningProcess -join ', ')）"
    }
}

try {
    Write-Host "=== M1 demo 开始 ==="
    Write-Host "JAVA_HOME   = $env:JAVA_HOME"
    Write-Host "后端目录    = $backend"
    Write-Host "临时目录    = $tmpDir"
    Write-Host ""

    if (-not (Test-Path (Join-Path $backend "mvnw.cmd"))) {
        throw "找不到 backend/mvnw.cmd，请从仓库根目录运行本脚本。"
    }

    Write-Host "--- 1. 启动后端（端口 $port，H2 内存库）---"
    # PowerShell 5.1 -> 原生程序传参易被吃掉引号，这里用 cmd /c 承接 maven 参数；
    # JSON body 一律先落文件，再用 curl.exe --data-binary "@file" 提交。
    $script:launcher = Start-Process -FilePath "cmd.exe" `
        -ArgumentList @("/c", "mvnw.cmd -q spring-boot:run -Dspring-boot.run.arguments=--server.port=$port") `
        -WorkingDirectory $backend `
        -RedirectStandardOutput $stdoutLog `
        -RedirectStandardError $stderrLog `
        -WindowStyle Hidden `
        -PassThru

    $ready = Wait-ForServer -TimeoutSeconds 60
    if (-not $ready) {
        Write-Host "后端启动失败，日志尾部："
        if (Test-Path $stdoutLog) { Get-Content $stdoutLog -Tail 40 | Write-Host }
        if (Test-Path $stderrLog) { Get-Content $stderrLog -Tail 40 | Write-Host }
        throw "等待 $baseUrl/api/projects 超时（60 秒）"
    }
    Write-Host "后端已就绪：$baseUrl"
    Write-Host ""

    Write-Host "--- 2. 创建项目（中文名，验证 slug；imageName 显式指定）---"
    $projectBody = @'
{"name":"商店 API","repoUrl":"https://example.com/shop-api.git","imageName":"shop-api"}
'@
    $projectBodyFile = Join-Path $tmpDir "project.json"
    Write-Utf8File -Path $projectBodyFile -Content $projectBody
    $created = Invoke-Api -Method "POST" -Path "/api/projects" -BodyFile $projectBodyFile
    $projectId = $created.Json.id
    Write-Host ("HTTP {0}  id={1}  name={2}  slug={3}  imageName={4}" -f `
        $created.Code, $created.Json.id, $created.Json.name, $created.Json.slug, $created.Json.imageName)
    if ($created.Json.slug -ne "商店-api") {
        throw "中文 slug 不符合预期：$($created.Json.slug)"
    }
    Write-Host "CHECK 通过：中文项目名生成 slug=商店-api"
    Write-Host ""

    Write-Host "--- 3. 写 3 个变量（第 3 个为敏感值）---"
    $variables = @(
        @{ key = "spring.datasource.url"; value = "jdbc:mysql://db.example.com:3306/shop?useUnicode=true"; isSecret = $false; remark = "数据库地址" },
        @{ key = "spring.datasource.username"; value = "shop_user"; isSecret = $false; remark = $null },
        @{ key = "spring.datasource.password"; value = $secretPlain; isSecret = $true; remark = "敏感值，响应中不应下发" }
    )
    foreach ($variable in $variables) {
        $bodyFile = Join-Path $tmpDir (([guid]::NewGuid().ToString("N")) + ".json")
        Write-Utf8File -Path $bodyFile -Content ($variable | ConvertTo-Json -Compress)
        $saved = Invoke-Api -Method "POST" -Path "/api/projects/$projectId/variables" -BodyFile $bodyFile
        $valueText = if ($null -eq $saved.Json.value) { "(null，敏感值不下发)" } else { $saved.Json.value }
        Write-Host ("HTTP {0}  key={1}  isSecret={2}  hasValue={3}  value={4}" -f `
            $saved.Code, $saved.Json.key, $saved.Json.isSecret, $saved.Json.hasValue, $valueText)
    }
    Write-Host ""

    Write-Host "--- 4. 写 2 个配置输出 ---"
    $outputs = @(
        @{ name = "app-env"; format = "ENV"; anchor = "DEPLOY"; targetPath = ".env"; template = $null; enabled = $true; sort = 0 },
        @{ name = "app-yml"; format = "YML"; anchor = "DEPLOY"; targetPath = "config/application-prod.yml"; template = $null; enabled = $true; sort = 1 }
    )
    foreach ($output in $outputs) {
        $bodyFile = Join-Path $tmpDir (([guid]::NewGuid().ToString("N")) + ".json")
        Write-Utf8File -Path $bodyFile -Content ($output | ConvertTo-Json -Compress)
        $saved = Invoke-Api -Method "POST" -Path "/api/projects/$projectId/config-outputs" -BodyFile $bodyFile
        Write-Host ("HTTP {0}  id={1}  name={2}  format={3}  anchor={4}  targetPath={5}" -f `
            $saved.Code, $saved.Json.id, $saved.Json.name, $saved.Json.format,
            $saved.Json.anchor, $saved.Json.targetPath)
    }
    Write-Host ""

    Write-Host "--- 5. 解析预览 /api/projects/$projectId/preview ---"
    $preview = Invoke-Api -Method "GET" -Path "/api/projects/$projectId/preview"
    Write-Host "完整响应（ConvertTo-Json -Depth 10）："
    Write-Host ($preview.Json | ConvertTo-Json -Depth 10)
    Write-Host ""

    Write-Host "逐文件内容："
    $envContent = ""
    $ymlContent = ""
    foreach ($file in @($preview.Json.files)) {
        Write-Host ("--- {0} [{1}] -> {2} ---" -f $file.name, $file.format, $file.targetPath)
        Write-Host $file.content
        if ($file.format -eq "ENV") { $envContent = $file.content }
        if ($file.format -eq "YML") { $ymlContent = $file.content }
    }

    Write-Host "--- 6. 断言 ---"
    if ($preview.Text.Contains($secretPlain)) {
        throw "预览响应中出现了敏感明文 $secretPlain"
    }
    Write-Host "CHECK 通过：预览响应整体不含敏感明文 $secretPlain"
    if (-not $envContent.Contains('SPRING_DATASOURCE_PASSWORD="********"')) {
        throw ".env 中未找到脱敏后的 SPRING_DATASOURCE_PASSWORD"
    }
    Write-Host 'CHECK 通过：.env 中为 SPRING_DATASOURCE_PASSWORD="********"'
    if (-not $ymlContent.Contains("password: '********'")) {
        throw "application-prod.yml 中未找到脱敏后的 password"
    }
    Write-Host "CHECK 通过：application-prod.yml 中为 password: '********'"
    Write-Host ""
    Write-Host "=== M1 demo 通过 ==="
} catch {
    Write-Host ""
    Write-Host "=== M1 demo 失败 ==="
    Write-Host $_.Exception.Message
    $exitCode = 1
} finally {
    Stop-DemoServer
    Remove-Item -Recurse -Force $tmpDir -ErrorAction SilentlyContinue
}

exit $exitCode
