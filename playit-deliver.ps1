$ErrorActionPreference = "Stop"
$env:JAVA_HOME = 'M:\jdk-21.0.13.1+2'
$env:JAVA_TOOL_OPTIONS = '-Duser.home=M:\user'
$buildTools = 'M:\sdk\build-tools\36.0.0'
$checkPath = Join-Path $PSScriptRoot 'mochy\app\build\outputs\apk'
$apks = @(Get-ChildItem -LiteralPath $checkPath -Recurse -Filter '*.apk' | Where-Object Name -match 'arm64-foss-debug')
if ($apks.Count -ne 1) {throw 'Expected one arm64 APK'}
$apk = $apks[0].FullName
& "$buildTools\apksigner.bat" verify --verbose $apk
if ($LASTEXITCODE) {throw 'APK verification failed'}
$details = & "$buildTools\aapt2.exe" dump badging $apk
if ($LASTEXITCODE) {throw 'Invalid APK'}
$details | Select-String '^(package:|sdkVersion:|native-code:|application-label:|launchable-activity:)'
if (!($details -match "name='com.mochy.mochymusic.debug'")) {throw 'Unexpected package'}
if (!($details -match "application-label:'Playit'")) {throw 'Wrong Playit label'}
$old = Join-Path (Split-Path -Parent $PSScriptRoot) 'outputs\Mochy-Music-Rajdeep-arm64.apk'
$priorSigner = (& "$buildTools\apksigner.bat" verify --print-certs $old | Select-String "certificate SHA-256 digest").Line
$newSigner = (& "$buildTools\apksigner.bat" verify --print-certs $apk | Select-String "certificate SHA-256 digest").Line
if (!$priorSigner -or ($priorSigner -ne $newSigner)) { throw 'Old APK signing certificate differs' }
Write-Output 'Same signing certificate as previous APK'
$destination = Join-Path (Split-Path -Parent $PSScriptRoot) 'outputs\Playit-arm64.apk'
Copy-Item -LiteralPath $apk -Destination $destination -Force
Get-Item -LiteralPath $destination | Select-Object Name,Length
