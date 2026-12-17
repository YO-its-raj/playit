$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath "$PSScriptRoot\mochy"
$zipFile = Join-Path $PSScriptRoot 'playit-source.zip'
$destination = Join-Path (Split-Path -Parent $PSScriptRoot) 'outputs\Playit-Source.zip'
$prefix = 'Playit/'
git -c core.autocrlf=false archive --format=zip "--prefix=$prefix" -o $zipFile HEAD
if ($LASTEXITCODE) {throw 'git archive failed'}
$allowed = @('app/src', 'tools/playit', 'MUSIC-STYLES.md', 'NOTICE', 'sdk37.gradle','app/build.gradle.kts','README.md','fastlane/metadata/android/en-US')
$diff = git -c core.autocrlf=false diff --name-only -- $allowed
$added = git ls-files --others --exclude-standard -- $allowed
$edits = @($diff) + @($added)
$files = git ls-files --cached --others --exclude-standard -- $allowed
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($zipFile, 'Update')
try {
    foreach ($file in ($edits | Sort-Object -Unique)) {
        if ($file -notin $files) { throw "Unexpected source change $file" }
        $name = $prefix + $file
        $entry = $zip.GetEntry($name)
        if ($entry) { $entry.Delete() }
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Resolve-Path -LiteralPath $file).Path, $name) | Out-Null
    }
} finally { $zip.Dispose() }
Copy-Item -LiteralPath $zipFile -Destination $destination -Force
Get-Item -LiteralPath $destination | Select-Object Name, Length, LastWriteTime
