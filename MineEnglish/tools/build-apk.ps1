param(
    [Parameter(Mandatory = $true)][string]$OutputDirectory,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$BuildFolder,
    [string]$Python = 'python'
)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (-not $Sdk) { $Sdk = Join-Path $project '.build/sdk' }
$Sdk = (Resolve-Path -LiteralPath $Sdk).Path
if (-not $Jdk) {
    $Jdk = Split-Path -Parent (Split-Path -Parent (Get-Command javac.exe).Source)
}
$buildTools = Join-Path $Sdk 'build-tools/35.0.0'
$androidJar = Join-Path $Sdk 'platforms/android-35/android.jar'
if (-not $BuildFolder) {
    $BuildFolder = Join-Path ([System.IO.Path]::GetTempPath()) 'mine-english-apk'
}
$output = [System.IO.Path]::GetFullPath($OutputDirectory, (Get-Location).Path)
$work = Join-Path $BuildFolder ('apk-' + [Guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$assets = Join-Path $work 'assets'
New-Item -ItemType Directory -Path $output, $classes, $assets -Force | Out-Null
$projectBuild = Join-Path $project '.build'
New-Item -ItemType Directory -Path $projectBuild -Force | Out-Null
$packageJar = Join-Path $work 'android.jar'
Copy-Item -LiteralPath $androidJar -Destination $packageJar
$source = Join-Path $work 'source'
Copy-Item -LiteralPath (Join-Path $project 'app/src/main') -Destination $source -Recurse

function Invoke-BuildTool([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Executable exited with code $LASTEXITCODE." }
}

$java = Join-Path $Jdk 'bin/java.exe'
$javac = Join-Path $Jdk 'bin/javac.exe'
$keytool = Join-Path $Jdk 'bin/keytool.exe'
$aapt = Join-Path $buildTools 'aapt2.exe'
$signer = Join-Path $buildTools 'lib/apksigner.jar'
$dexer = Join-Path $buildTools 'lib/d8.jar'
$compiledResources = Join-Path $work 'resources.zip'
$base = Join-Path $work 'base.apk'
$dexFile = Join-Path $work 'classes.dex'
$aligned = Join-Path $work 'aligned.apk'
$signed = Join-Path $work 'signed.apk'
$delivery = Join-Path $output '矿山工程英语.apk'

Invoke-BuildTool $Python @((Join-Path $PSScriptRoot 'export-lexicon.py'), '--output', $output)
Copy-Item -LiteralPath (Join-Path $output '矿山工程英语词库.json') -Destination (Join-Path $assets 'MineEnglish.json')
Copy-Item -LiteralPath (Join-Path $output '矿山工程英语词库来源与许可.txt') -Destination (Join-Path $assets 'LexiconSources.txt')
Copy-Item -LiteralPath (Join-Path $project 'releases/history.json') -Destination (Join-Path $assets 'UpdateHistory.json')
Invoke-BuildTool $aapt @('compile', '--dir', (Join-Path $source 'res'), '-o', $compiledResources)
Invoke-BuildTool $aapt @('link', '-I', $packageJar, '--manifest', (Join-Path $source 'AndroidManifest.xml'),
    '-A', $assets, '-o', $base, $compiledResources)
$javaSources = Get-ChildItem -LiteralPath (Join-Path $source 'java') -Recurse -File -Filter '*.java' |
    ForEach-Object { $_.FullName }
Invoke-BuildTool $javac (@('--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-classpath', $androidJar, '-d', $classes) + $javaSources)
$classFiles = Get-ChildItem -LiteralPath $classes -File -Recurse -Filter '*.class' | ForEach-Object { $_.FullName }
Invoke-BuildTool $java (@('-cp', $dexer, 'com.android.tools.r8.D8', '--release', '--min-api', '26',
    '--lib', $androidJar, '--output', $work) + $classFiles)
Invoke-BuildTool $Python @('-c',
    'import sys,zipfile; f=zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED); f.write(sys.argv[2], "classes.dex"); f.close()',
    $base, $dexFile)
Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-p', '4', $base, $aligned)

$keystore = Join-Path $project '.build/mine-english-test.p12'
if (!(Test-Path -LiteralPath $keystore)) {
    Invoke-BuildTool $keytool @('-genkeypair', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
        '-storetype', 'PKCS12', '-keystore', $keystore, '-storepass', 'android',
        '-alias', 'mineenglish', '-dname', 'CN=Mine English Local Test,O=Mine English')
}
Invoke-BuildTool $java @('-jar', $signer, 'sign', '--ks', $keystore, '--ks-key-alias', 'mineenglish',
    '--ks-pass', 'pass:android', '--v4-signing-enabled', 'false', '--out', $signed, $aligned)
Invoke-BuildTool $java @('-jar', $signer, 'verify', '--verbose', '--print-certs', $signed)
Copy-Item -LiteralPath $signed -Destination $delivery -Force
Get-Item -LiteralPath $delivery | Select-Object FullName, Length
