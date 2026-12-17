$env:JAVA_HOME = 'M:\jdk-21.0.13.1+2'
$env:ANDROID_HOME = 'M:\sdk'
$env:ANDROID_USER_HOME = 'M:\user\.android'
$env:GRADLE_USER_HOME = 'M:\g'
$env:JAVA_TOOL_OPTIONS = '-Duser.home=M:\user -Dfile.encoding=UTF-8'
Set-Location M:\mochy
& M:\gradle-9.3.1\bin\gradle.bat --max-workers=5 --no-configuration-cache --console=plain '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xmx6600m -Dfile.encoding=UTF-8 -Duser.home=M:\user -XX:+UseParallelGC' @args *> M:\build.log
$buildStatus = $LASTEXITCODE
Get-Content M:\build.log -Tail 28
exit $buildStatus
