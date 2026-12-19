param([switch]$Stop)

$ErrorActionPreference = 'Stop'
$toolsPath = Join-Path $PSScriptRoot '.local-tools'
$settingsPath = Join-Path $toolsPath 'local-settings.json'
$jar = Join-Path $PSScriptRoot 'target\logistic-only-0.1.0-SNAPSHOT-exec.jar'
$dataPath = Join-Path $toolsPath 'mysql-data'
$appUrl = 'http://127.0.0.1:8080/'
$dbPort = 33316

if (-not (Test-Path -LiteralPath $settingsPath)) {
    throw 'Готовая локальная среда не найдена. Для настройки с нуля см. README.md.'
}
$settings = Get-Content -LiteralPath $settingsPath -Raw | ConvertFrom-Json

function Find-Tool($pattern, $file) {
    $folder = Get-ChildItem -LiteralPath $toolsPath -Directory -Filter $pattern | Select-Object -First 1
    if (-not $folder) { throw "Не найден локальный компонент $pattern. См. README.md." }
    $path = Join-Path $folder.FullName $file
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Не найден $path" }
    return $path
}

function Tracked-Process($name, $executable) {
    $record = Join-Path $toolsPath "$name.pid.json"
    if (Test-Path -LiteralPath $record) {
        $info = Get-Content -LiteralPath $record -Raw | ConvertFrom-Json
        $process = Get-Process -Id $info.id -ErrorAction SilentlyContinue
        if ($process -and $process.Path -eq $executable -and $process.StartTime.ToUniversalTime().Ticks.ToString() -eq $info.started) {
            return $process
        }
    }
}

function Start-LocalProcess($name, $executable, $arguments) {
    $process = Start-Process -FilePath $executable -ArgumentList $arguments -WorkingDirectory $PSScriptRoot `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $toolsPath "$name.out.log") `
        -RedirectStandardError (Join-Path $toolsPath "$name.err.log")
    @{id=$process.Id; started=$process.StartTime.ToUniversalTime().Ticks.ToString()} | ConvertTo-Json -Compress |
        Set-Content -LiteralPath (Join-Path $toolsPath "$name.pid.json") -Encoding UTF8
    return $process
}

function Port-Open($port) {
    $connection = [System.Net.Sockets.TcpClient]::new()
    try { $connection.Connect('127.0.0.1', $port); return $true }
    catch [System.Net.Sockets.SocketException] { return $false }
    finally { $connection.Dispose() }
}

$java = Find-Tool 'jdk-*' 'bin\java.exe'
$mysqld = Find-Tool 'mysql-*-winx64' 'bin\mysqld.exe'
$app = Tracked-Process 'logistic-app' $java
$mysql = Tracked-Process 'logistic-mysql' $mysqld

if ($Stop) {
    if ($app) { Stop-Process -Id $app.Id }
    if ($mysql) {
        $mysqladmin = Join-Path (Split-Path -Parent $mysqld) 'mysqladmin.exe'
        $oldPassword = $env:MYSQL_PWD
        try {
            $env:MYSQL_PWD = $settings.rootPassword
            & $mysqladmin --protocol=TCP --host=127.0.0.1 --port=$dbPort --user=root shutdown
            if ($LASTEXITCODE -ne 0) { throw 'Не удалось штатно остановить MySQL.' }
        } finally { $env:MYSQL_PWD = $oldPassword }
    }
    Write-Output 'Logistic Only остановлен.'
    return
}

if (-not (Test-Path -LiteralPath $jar)) { throw 'Не найден JAR. Сначала соберите проект: mvn package.' }
if (-not (Test-Path -LiteralPath (Join-Path $dataPath 'mysql.ibd'))) { throw 'Не найдена локальная база MySQL. См. README.md.' }
if (-not $app -and (Port-Open 8080)) { throw 'Порт 8080 занят другим приложением.' }
if (-not $mysql -and (Port-Open $dbPort)) { throw "Порт $dbPort занят другим процессом." }

if (-not $mysql) {
    $basePath = Split-Path -Parent (Split-Path -Parent $mysqld)
    $mysql = Start-LocalProcess 'logistic-mysql' $mysqld @('--no-defaults', "--basedir=`"$basePath`"", "--datadir=`"$dataPath`"",
        '--bind-address=127.0.0.1', "--port=$dbPort", '--mysqlx=OFF', '--console')
}
for ($attempt = 0; $attempt -lt 40 -and -not (Port-Open $dbPort); $attempt++) {
    if ($mysql.HasExited) { break }
    Start-Sleep -Milliseconds 250
}
if (-not (Port-Open $dbPort)) { throw "MySQL не запустилась. См. $toolsPath\logistic-mysql.err.log" }

if (-not $app) {
    $oldDbUrl = $env:DB_URL
    $oldDbUser = $env:DB_USER
    $oldDbPassword = $env:DB_PASSWORD
    $oldSecure = $env:SESSION_SECURE
    try {
        $env:DB_URL = "jdbc:mysql://127.0.0.1:$dbPort/$($settings.database)"
        $env:DB_USER = $settings.user
        $env:DB_PASSWORD = $settings.password
        $env:SESSION_SECURE = 'false'
        $app = Start-LocalProcess 'logistic-app' $java @('-jar', "`"$jar`"", '--server.address=127.0.0.1', '--server.port=8080')
    } finally {
        $env:DB_URL = $oldDbUrl
        $env:DB_USER = $oldDbUser
        $env:DB_PASSWORD = $oldDbPassword
        $env:SESSION_SECURE = $oldSecure
    }
}

for ($attempt = 0; $attempt -lt 45; $attempt++) {
    if ($app.HasExited) { break }
    try {
        $page = Invoke-WebRequest -Uri $appUrl -UseBasicParsing -TimeoutSec 2
        if ($page.StatusCode -eq 200 -and $page.Content.Contains('<title>Logistic Only</title>')) {
            Write-Output "Logistic Only открыт по адресу $appUrl"
            return
        }
    } catch { Start-Sleep -Milliseconds 500 }
}
throw "Приложение не ответило. См. $toolsPath\logistic-app.out.log и $toolsPath\logistic-app.err.log"
