$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath "$PSScriptRoot\mochy"
$zipFile = Join-Path $PSScriptRoot 'music-styles-source.zip'
$destination = Join-Path (Split-Path -Parent $PSScriptRoot) 'outputs\Mochy-Music-Source.zip'
$prefix = 'Mochy-Music/'
git -c core.autocrlf=false archive --format=zip "--prefix=$prefix" -o $zipFile HEAD
if ($LASTEXITCODE) {throw 'git archive failed'}
$files = git ls-files --cached --others --exclude-standard -- 'app/src/main/kotlin/com/mochyy/mochymusic/*.kt' 'app/src/main/res/values/music_look.xml' 'MUSIC-STYLES.md' 'sdk37.gradle'
$diff = git diff --name-only -- app/src/main
$added = git ls-files --others --exclude-standard -- app/src/main
$edits = @('MUSIC-STYLES.md', 'sdk37.gradle') + $diff + $added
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
