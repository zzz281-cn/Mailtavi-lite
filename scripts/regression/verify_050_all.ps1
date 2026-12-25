$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = Join-Path $HOME '.jdks\temurin-17'
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_SERIAL = 'emulator-5580'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$gradle = Join-Path $HOME '.gradle\bootstrap\gradle-8.11.1\bin\gradle.bat'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$emu = Join-Path $env:ANDROID_HOME 'emulator\emulator.exe'
$bt = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'
$apksigner = Join-Path $bt 'apksigner.bat'
$aapt2 = Join-Path $bt 'aapt2.exe'
$repo = (Resolve-Path (Join-Path $PSScriptRoot "../..")).Path
$debugApk = Join-Path $repo 'app\build\outputs\apk\debug\app-debug.apk'
$unsignedApk = Join-Path $repo 'app\build\outputs\apk\release\app-release-unsigned.apk'

Set-Location $repo
Write-Host '=== 1. Lint + Full Unit Tests + Debug + Unsigned R8 Release (NO signing!) ==='
& $gradle :app:lintDebug testDebugUnitTest :core:backup:test :core:model:test :core:network:test :core:otp:test :core:protocol-graph:test :core:protocol-imap:test :core:protocol-smtp:test :app:assembleDebug :app:assembleRelease --offline
if ($LASTEXITCODE -ne 0) { throw "Gradle build/test failed with $LASTEXITCODE" }

Write-Host '=== 2. Unit test summary (deduplicated) ==='
$utotal = 0; $ufail = 0; $uerr = 0; $uskip = 0; $usuites = 0
Get-ChildItem -Path $repo -Recurse -Filter 'TEST-*.xml' | Where-Object { $_.FullName -match '\\test-results\\' -and $_.FullName -notmatch 'testReleaseUnitTest' } | ForEach-Object {
  [xml]$doc = Get-Content $_.FullName -Encoding UTF8
  $s = $doc.testsuite
  $usuites++
  $utotal += [int]$s.tests; $ufail += [int]$s.failures; $uerr += [int]$s.errors; $uskip += [int]$s.skipped
}
Write-Host "UNIT_SUMMARY: suites=$usuites tests=$utotal failures=$ufail errors=$uerr skipped=$uskip"

Write-Host '=== 3. Lint report ==='
Get-Content (Join-Path $repo 'app\build\reports\lint-results-debug.txt')

Write-Host '=== 4. Verify Debug & Unsigned R8 Release APKs ==='
foreach ($p in @($debugApk, $unsignedApk)) {
  $fi = Get-Item $p
  $h = (Get-FileHash $p -Algorithm SHA256).Hash.ToLower()
  $badge = (& $aapt2 dump badging $p | Select-String -Pattern "^package:|^application-debuggable" | ForEach-Object { $_.Line }) -join ' | '
  Write-Host "APK: $($fi.FullName) | $($fi.Length) B | sha256=$h | $badge"
}
$ErrorActionPreference = 'Continue'
Write-Host '--- apksigner verify unsigned ---'
& $apksigner verify --print-certs $unsignedApk 2>&1 | Select-Object -First 3
$ErrorActionPreference = 'Stop'

$emuProc = $null
try {
  Write-Host '=== 5. Boot isolated read-only emulator-5580 & run instrumented tests ==='
  $emuProc = Start-Process -FilePath $emu -ArgumentList @('-avd','zmail_api34','-port','5580','-read-only','-no-snapshot','-no-window','-no-audio','-no-boot-anim') -PassThru -WindowStyle Hidden
  Write-Host "Emulator PID=$($emuProc.Id)"
  & $adb -s emulator-5580 wait-for-device
  $booted = $false
  for ($i = 0; $i -lt 120; $i++) {
    $bc = (& $adb -s emulator-5580 shell getprop sys.boot_completed 2>$null) -join ''
    if ($bc.Trim() -eq '1') { $booted = $true; break }
    Start-Sleep -Seconds 2
  }
  if (-not $booted) { throw 'emulator-5580 boot timeout' }
  Write-Host 'Emulator booted!'
  Start-Sleep -Seconds 3
  & $adb -s emulator-5580 shell wm dismiss-keyguard | Out-Null

  Set-Location $repo
  & $gradle :core:storage:connectedDebugAndroidTest :core:sync:connectedDebugAndroidTest --offline
  if ($LASTEXITCODE -ne 0) { throw "connectedDebugAndroidTest failed with $LASTEXITCODE" }

  Write-Host '=== 6. Instrumented test cases ==='
  $itotal = 0; $ifail = 0; $ierr = 0; $iskip = 0
  Get-ChildItem -Path $repo -Recurse -Filter 'TEST-*.xml' | Where-Object { $_.FullName -match 'androidTest-results' } | ForEach-Object {
    [xml]$doc = Get-Content $_.FullName -Encoding UTF8
    $s = $doc.testsuite
    $itotal += [int]$s.tests; $ifail += [int]$s.failures; $ierr += [int]$s.errors; $iskip += [int]$s.skipped
    $s.testcase | ForEach-Object { Write-Host "  - $($_.classname)#$($_.name) ($($_.time)s)" }
  }
  Write-Host "INSTRUMENTED_SUMMARY: tests=$itotal failures=$ifail errors=$ierr skipped=$iskip"
} finally {
  Write-Host '=== 7. Cleaning up emulator ==='
  $ErrorActionPreference = 'Continue'
  & $adb -s emulator-5580 emu kill 2>$null | Out-Null
  Start-Sleep -Seconds 3
  if ($emuProc -and -not $emuProc.HasExited) { Stop-Process -Id $emuProc.Id -Force -ErrorAction SilentlyContinue }
  Start-Sleep -Seconds 2
  & $adb devices -l
  $ks = Get-ChildItem -Path $repo -Recurse -Include '*.jks','*.keystore','keystore.properties' -ErrorAction SilentlyContinue
  Write-Output "REPO_KEYSTORE_COUNT: $(@($ks).Count)"
}
