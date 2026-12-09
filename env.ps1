$env:JAVA_HOME = Join-Path $PSScriptRoot 'tools\jdk'
$env:ANDROID_HOME = Join-Path $PSScriptRoot 'tools\android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = Join-Path $PSScriptRoot 'tools\android-user'
$env:GRADLE_USER_HOME = Join-Path $PSScriptRoot 'tools\gradle-home'
$env:Path = "$env:JAVA_HOME\bin;$PSScriptRoot\tools\gradle\gradle-8.11.1\bin;$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\cmdline-tools\latest\bin;$env:Path"
