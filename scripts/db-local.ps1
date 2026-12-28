param(
    [ValidateSet('start', 'stop')]
    [string]$Action = 'start'
)

$ErrorActionPreference = 'Stop'

$mysqlHome = 'C:\Program Files\MySQL\MySQL Server 8.4'
$binDir = Join-Path $mysqlHome 'bin'
$mysqld = Join-Path $binDir 'mysqld.exe'
$mysqladmin = Join-Path $binDir 'mysqladmin.exe'
$port = 33306
$repoDir = Split-Path -Parent $PSScriptRoot
$dataDir = Join-Path $repoDir 'data\mysql'
$logFile = Join-Path $dataDir 'err.log'
$pidFile = Join-Path $dataDir 'mysqld.pid'

function Invoke-Captured {
    param([string]$FileName, [string[]]$Arguments)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FileName
    $psi.Arguments = ($Arguments | ForEach-Object {
            if ($_ -match '\s') { '"' + $_ + '"' } else { $_ }
        }) -join ' '
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $p = [System.Diagnostics.Process]::Start($psi)
    $null = $p.StandardOutput.ReadToEnd()
    $null = $p.StandardError.ReadToEnd()
    $p.WaitForExit()
    return $p.ExitCode
}

function Test-DbAlive {
    $code = Invoke-Captured $mysqladmin @('--protocol=tcp', '-h', '127.0.0.1', '-P', "$port", '-u', 'root', 'ping')
    return ($code -eq 0)
}

if (-not (Test-Path $binDir)) {
    Write-Host "MySQL 8.4 binaries not found at $binDir"
    exit 1
}

if ($Action -eq 'stop') {
    if (Test-DbAlive) {
        $null = Invoke-Captured $mysqladmin @('--protocol=tcp', '-h', '127.0.0.1', '-P', "$port", '-u', 'root', 'shutdown')
        Write-Host "MySQL on port $port stopped"
    } else {
        Write-Host "MySQL on port $port is not running"
    }
    return
}

if (-not (Test-Path $dataDir)) {
    New-Item -ItemType Directory -Force -Path $dataDir | Out-Null
}

if (-not (Test-Path (Join-Path $dataDir 'mysql'))) {
    Write-Host "Initializing MySQL data directory at $dataDir"
    $code = Invoke-Captured $mysqld @('--initialize-insecure', "--basedir=$mysqlHome", "--datadir=$dataDir")
    if ($code -ne 0) {
        Write-Host "mysqld --initialize-insecure failed with exit code $code"
        exit 1
    }
}

if (Test-DbAlive) {
    Write-Host "MySQL already running on port $port"
    return
}

$argLine = "--basedir=`"$mysqlHome`" --datadir=`"$dataDir`" --port=$port --bind-address=127.0.0.1 --mysqlx-port=33360 --log-error=`"$logFile`" --pid-file=`"$pidFile`""
Start-Process -FilePath $mysqld -ArgumentList $argLine -WindowStyle Hidden

for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 1
    if (Test-DbAlive) {
        Write-Host "MySQL started on port $port"
        return
    }
}

Write-Host "MySQL failed to start on port $port"
if (Test-Path $logFile) {
    Write-Host "--- $logFile (tail) ---"
    Get-Content $logFile -Tail 20
}
exit 1
