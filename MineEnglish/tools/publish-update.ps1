param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [Parameter(Mandatory = $true)][ValidateNotNullOrEmpty()][string]$Notes,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Remote = '139.224.119.64',
    [string]$StageOnly
)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if ($Notes.Length -gt 1500) { throw 'Release notes must fit in 1500 characters.' }
if ($Remote -notmatch '^(?:[a-zA-Z0-9_.-]+@)?[a-zA-Z0-9][a-zA-Z0-9_.-]*$') { throw 'Invalid SSH destination.' }
if (-not $Sdk) { $Sdk = Join-Path $project '.build/sdk' }
if (-not $Jdk) { $Jdk = Split-Path -Parent (Split-Path -Parent (Get-Command javac.exe).Source) }
$Sdk = (Resolve-Path -LiteralPath $Sdk).Path
$apkPath = (Resolve-Path -LiteralPath $Apk).Path
$key = Join-Path $project '.build/mine-english-test.p12'
if (!(Test-Path -LiteralPath $key)) { throw 'The existing Mine English signing keystore is required.' }
$stage = Join-Path ([System.IO.Path]::GetTempPath()) ('mine-english-release-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
$verificationCopy = Join-Path $stage 'build.apk'
Copy-Item -LiteralPath $apkPath -Destination $verificationCopy
$java = Join-Path $Jdk 'bin/java.exe'
$buildTools = Join-Path $Sdk 'build-tools/35.0.0'
$cert = & $java -jar (Join-Path $buildTools 'lib/apksigner.jar') verify --print-certs $verificationCopy
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
$expected = '5db4f0f01da5a2fa0a89c5ac7819d8b43f5134760dcdbdb51e544430369e3943'
$pins = @($cert | Select-String 'certificate SHA-256 digest: ([a-f0-9]{64})')
if ($pins.Count -ne 1 -or $pins[0].Matches[0].Groups[1].Value -ne $expected) {
    throw 'APK signer does not match the previously distributed app.'
}
$badging = & (Join-Path $buildTools 'aapt2.exe') dump badging $verificationCopy
if ($LASTEXITCODE -ne 0) { throw 'Cannot read APK metadata.' }
$package = $badging | Select-String "^package: name='com\.mineenglish\.fieldbook' versionCode='([0-9]+)' versionName='([0-9][0-9A-Za-z.-]{0,39})'"
if (!$package) { throw 'APK package name or version is invalid.' }
$code = [int]$package.Matches[0].Groups[1].Value
$version = $package.Matches[0].Groups[2].Value
if ($code -lt 3) { throw 'The update feed requires an APK with the online updater.' }
$file = "mine-english-$code.apk"
Move-Item -LiteralPath $verificationCopy -Destination (Join-Path $stage $file)
$stagedApk = Join-Path $stage $file
$length = (Get-Item -LiteralPath $stagedApk).Length
if ($length -gt 100MB) { throw 'APK exceeds the client size limit.' }
$payload = [ordered]@{
    format = 1
    packageName = 'com.mineenglish.fieldbook'
    versionCode = $code
    versionName = $version
    changes = $Notes
    size = $length
    sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $stagedApk).Hash.ToLowerInvariant()
}
$payloadFile = Join-Path $stage 'payload.json'
$manifest = Join-Path $stage 'update.json'
[IO.File]::WriteAllText($payloadFile, ($payload | ConvertTo-Json -Compress), [Text.UTF8Encoding]::new($false))
& $java (Join-Path $PSScriptRoot 'SignUpdateManifest.java') $key $payloadFile $manifest
if ($LASTEXITCODE -ne 0) { throw 'Cannot sign update manifest.' }

if ($StageOnly) {
    New-Item -ItemType Directory -Path $StageOnly -Force | Out-Null
    Copy-Item -LiteralPath $stagedApk, $manifest -Destination $StageOnly -Force
    Get-Item -LiteralPath (Join-Path $StageOnly $file), (Join-Path $StageOnly 'update.json') | Select-Object FullName, Length
    return
}

$options = @('-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', '-o', 'StrictHostKeyChecking=yes')
$remoteStage = & ssh @options $Remote 'mktemp -d /srv/mine-english/mine-english/.incoming.XXXXXXXX'
if ($LASTEXITCODE -ne 0 -or $remoteStage -notmatch '^/srv/mine-english/mine-english/\.incoming\.[a-zA-Z0-9]+$') {
    throw 'Cannot create a staging directory on the update server.'
}
Copy-Item -LiteralPath (Join-Path $project 'server/publish-release.sh') -Destination $stage
& scp @options $stagedApk $manifest (Join-Path $stage 'publish-release.sh') ("${Remote}:${remoteStage}/")
if ($LASTEXITCODE -ne 0) { throw 'Uploading the release failed. No release was activated.' }
& ssh @options $Remote "tr -d '\r' < '$remoteStage/publish-release.sh' | bash -s -- '$remoteStage' '$file'"
if ($LASTEXITCODE -ne 0) { throw 'The server did not activate the release.' }
