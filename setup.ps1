$ErrorActionPreference = 'Stop'
Set-Location M:\
function Install-AndroidTool($url, $dir, $strip = 1) {
    [xml]$metadata = Get-Content sdk.xml -Raw
    $package = $metadata.SelectSingleNode("//complete[url='$url']")
    if (!$package) {throw "missing $url"}
    if (!(Test-Path $url) -or (Get-Item $url).Length -ne [long]$package.size) {
        curl.exe --retry 4 --retry-delay 2 -fsSL "https://dl.google.com/android/repository/$url" -o $url
        if ($LASTEXITCODE) {throw "download $url"}
    }
    if((Get-FileHash $url -Algorithm SHA1).Hash -ne $package.checksum.InnerText) {throw "hash $url"}
    New-Item -ItemType Directory "sdk\$dir" -Force | Out-Null
    tar.exe -xf $url -C "sdk\$dir" "--strip-components=$strip"
    if ($LASTEXITCODE) {throw "extract $url"}
    Write-Output "Extracted $dir"
}
switch ($args[0]) {
    ndk {Install-AndroidTool android-ndk-r27-windows.zip ndk\27.0.12077973}
    cmake {Install-AndroidTool cmake-3.22.1-windows.zip cmake\3.22.1 0}
    platform {Install-AndroidTool platform-37.0_r02.zip platforms\android-37}
    tools {Install-AndroidTool build-tools_r36_windows.zip build-tools\36.0.0}
    tools37 {Install-AndroidTool build-tools_r37_windows.zip build-tools\37.0.0}
    gradle {
        curl.exe -fsSL --retry 3 https://services.gradle.org/distributions/gradle-9.3.1-bin.zip -o gradle.zip
        if ((Get-FileHash gradle.zip).Hash -ne (curl.exe -fsSL https://services.gradle.org/distributions/gradle-9.3.1-bin.zip.sha256)) {throw 'gradle hash'}
        tar.exe -xf gradle.zip
    }
}
