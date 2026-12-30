# Optional release check. No settings from the normal Playit profile are used.
param(
    [Parameter(Mandatory)][string]$Exe,
    [string]$Query = 'Never Gonna Give You Up Rick Astley',
    [ValidateRange(0,3)][int]$ResultIndex = 0,
    [ValidateRange(0,15000)][int]$WarmMs = 0,
    [string]$TestRoot = [System.IO.Path]::GetTempPath()
)
$ErrorActionPreference = 'Stop'
$path = (Resolve-Path -LiteralPath $Exe).Path
$dir = Join-Path $TestRoot ("Playit-check-" + [guid]::NewGuid().ToString('N'))
New-Item -Path $dir -ItemType Directory | Out-Null
$portable = Join-Path $dir 'Playit-Desktop-x64.exe'
Copy-Item -LiteralPath $path -Destination $portable
$oldData = $env:MOCHY_DATA_DIR
$oldTour = $env:MOCHY_TOUR_DIR
$oldPath = $env:Path
try {
    $env:MOCHY_DATA_DIR = $dir
    $env:MOCHY_TOUR_DIR = $null
    $env:Path = "$env:SystemRoot\System32;$env:SystemRoot"
    if ($Query.Contains('"') -or $Query.EndsWith('\')) { throw 'Use a search phrase without double quotes or trailing backslashes.' }
    $arguments = @('--audio-check','--search',('"' + $Query + '"'),'--result-index',"$ResultIndex",'--warm-ms',"$WarmMs")
    $process = Start-Process -FilePath $portable -ArgumentList $arguments -WorkingDirectory $dir -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $dir 'stdout.txt') -RedirectStandardError (Join-Path $dir 'stderr.txt')
    if (!$process.WaitForExit(120000)) {
        $process.Kill()
        throw "Audio check timed out in $dir"
    }
    $process.WaitForExit()
    $log = Join-Path $dir 'Playit-Desktop\mochy.log'
    if ($process.ExitCode -ne 0 -or !(Test-Path -LiteralPath $log)) {
        if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 6 }
        Get-Content -LiteralPath (Join-Path $dir 'stderr.txt') -Tail 6
        throw "Audio check failed with exit code $($process.ExitCode) in $dir"
    }
    $line = Get-Content -LiteralPath $log -Encoding UTF8 | Where-Object { $_.StartsWith('{') } | Select-Object -Last 1
    $result = $line | ConvertFrom-Json
    if ($result.position -lt 10 -or $result.output_hz -le 0 -or !$result.id -or !$result.provider) {
        throw "No audio output confirmed in $dir"
    }
    $line
} finally {
    $env:Path = $oldPath
    $env:MOCHY_DATA_DIR = $oldData
    $env:MOCHY_TOUR_DIR = $oldTour
    if (Test-Path -LiteralPath $portable) { Remove-Item -LiteralPath $portable -ErrorAction SilentlyContinue }
}
