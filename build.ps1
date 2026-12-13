# 离线构建脚本：用本机 JDK + 本地 Paper/Purpur 服务器目录里的 libraries 编译打包，不联网、不依赖构建工具
#
# 服务器目录（需包含 libraries 子目录）按以下优先级确定：
#   1. 命令行参数 -ServerRoot
#   2. 本机配置文件 build.local.ps1（已在 .gitignore 中，不会提交）
#   3. 环境变量 YUNQI_SERVER_ROOT
#   4. 从脚本所在目录逐级向上查找包含 libraries 的目录
# JDK 目录：-JdkHome > build.local.ps1 中的 $JdkHome > 环境变量 JAVA_HOME
#
# 用法示例：
#   .\build.ps1
#   .\build.ps1 -ServerRoot "D:\servers\paper-26.2"
#   .\build.ps1 -JdkHome "C:\Program Files\Java\jdk-25.0.2+10"

param(
    [string]$ServerRoot,
    [string]$JdkHome
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot

# 本机配置：可覆盖 $ServerRoot / $JdkHome，该文件不入库
$localCfg = Join-Path $root 'build.local.ps1'
if (Test-Path $localCfg) { . $localCfg }

if (-not $JdkHome) { $JdkHome = $env:JAVA_HOME }
if (-not $ServerRoot) { $ServerRoot = $env:YUNQI_SERVER_ROOT }

if (-not $ServerRoot) {
    $dir = Get-Item $root
    while ($dir -and -not (Test-Path (Join-Path $dir.FullName 'libraries'))) { $dir = $dir.Parent }
    if ($dir) { $ServerRoot = $dir.FullName }
}

if (-not $ServerRoot -or -not (Test-Path (Join-Path $ServerRoot 'libraries'))) {
    throw '未找到服务器目录（需包含 libraries 子目录）。请用 -ServerRoot 参数、build.local.ps1 或环境变量 YUNQI_SERVER_ROOT 指定。'
}

$javac = Join-Path $JdkHome 'bin\javac.exe'
$jarTool = Join-Path $JdkHome 'bin\jar.exe'
if (-not $JdkHome -or -not (Test-Path $javac)) {
    throw '未找到 JDK。请用 -JdkHome 参数、build.local.ps1 或环境变量 JAVA_HOME 指定。'
}

$srcDir = Join-Path $root 'src\main\java'
$resDir = Join-Path $root 'src\main\resources'
$outDir = Join-Path $root 'out'

# 插件名与版本以 plugin.yml 为唯一来源，产物固定为 <name>-<version>.jar
$pluginYml = Get-Content (Join-Path $resDir 'plugin.yml') -Raw
$name = ([regex]::Match($pluginYml, '(?m)^name:\s*(\S+)')).Groups[1].Value
$version = ([regex]::Match($pluginYml, '(?m)^version:\s*(\S+)')).Groups[1].Value
$target = Join-Path $root "$name-$version.jar"

# 编译 classpath 直接取服务器 libraries 下全部 jar，避免写死任何依赖版本号
$classpath = ((Get-ChildItem (Join-Path $ServerRoot 'libraries') -Recurse -Filter *.jar |
        ForEach-Object { $_.FullName }) -join [IO.Path]::PathSeparator)

# javac / jar 会往 stderr 输出提示（如“使用了已过时的 API”），
# 若不临时放行会被 $ErrorActionPreference='Stop' 当成异常中断构建
function Invoke-Tool([string]$exe, [string[]]$toolArgs) {
    $ErrorActionPreference = 'Continue'
    & $exe @toolArgs 2>&1 | ForEach-Object { Write-Host $_ }
    return $LASTEXITCODE
}

if (Test-Path $outDir) { Remove-Item -Recurse -Force $outDir }
New-Item -ItemType Directory -Path $outDir | Out-Null

$sources = Get-ChildItem -Path $srcDir -Recurse -Filter *.java | ForEach-Object { $_.FullName }

$compileArgs = @('--release', '21', '-encoding', 'UTF-8', '-nowarn', '-cp', $classpath, '-d', $outDir) + $sources
$exitCode = Invoke-Tool $javac $compileArgs
if ($exitCode -ne 0) { Write-Host '编译失败' -ForegroundColor Red; exit $exitCode }

$exitCode = Invoke-Tool $jarTool @('--create', '--file', $target, '-C', $outDir, '.', '-C', $resDir, '.')
if ($exitCode -ne 0) { Write-Host '打包失败' -ForegroundColor Red; exit $exitCode }

Write-Host "构建完成: $target" -ForegroundColor Green
