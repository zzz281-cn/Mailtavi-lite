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
$zipalign = Join-Path $bt 'zipalign.exe'
$aapt2 = Join-Path $bt 'aapt2.exe'
$repo = (Resolve-Path (Join-Path $PSScriptRoot "../..")).Path
$tempSignDir = Join-Path $env:TEMP 'zmail-0.4.0-temp-test-signing'
New-Item -ItemType Directory -Force -Path $tempSignDir | Out-Null
$tempKs = Join-Path $tempSignDir 'ephemeral-test.jks'
$signedApk = Join-Path $tempSignDir 'Mailtavi-lite-0.4.0-TEMP-TEST-SIGNED.apk'
$unsignedApk = Join-Path $repo 'app\build\outputs\apk\release\app-release-unsigned.apk'
$debugApk = Join-Path $repo 'app\build\outputs\apk\debug\app-debug.apk'
$alignedApk = Join-Path $tempSignDir 'aligned-tmp.apk'
$mockScript = Join-Path $repo 'scripts\regression\mock_mail_fault_server.py'
$runner = Join-Path $repo 'scripts\regression\run_040_final_gaps.py'

Set-Location $repo
Write-Host '=== 1. Lint + Full Unit Tests + Debug + Unsigned R8 Release ==='
& $gradle :app:lintDebug testDebugUnitTest :core:backup:test :core:model:test :core:network:test :core:otp:test :core:protocol-graph:test :core:protocol-imap:test :core:protocol-smtp:test :app:assembleDebug :app:assembleRelease --offline
if ($LASTEXITCODE -ne 0) { throw "Gradle build/test failed with $LASTEXITCODE" }

Write-Host '=== 2. Sign separate temp-test-signed R8 Release outside repo ==='
$ephemPass = [guid]::NewGuid().ToString('N')
try {
  if (Test-Path $tempKs) { Remove-Item $tempKs -Force }
  if (Test-Path $alignedApk) { Remove-Item $alignedApk -Force }
  if (Test-Path $signedApk) { Remove-Item $signedApk -Force }
  & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -v -keystore $tempKs -alias tmptest -keyalg RSA -keysize 2048 -validity 7 -storepass $ephemPass -keypass $ephemPass -dname 'CN=TEMP TEST ONLY NOT PRODUCTION, O=Mailtavi Local Test, C=CN' | Out-Null
  if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
  & $zipalign -p -f 4 $unsignedApk $alignedApk
  if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }
  & $apksigner sign --ks $tempKs --ks-key-alias tmptest --ks-pass "pass:$ephemPass" --key-pass "pass:$ephemPass" --out $signedApk $alignedApk
  if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }
  Remove-Item $alignedApk -Force
} finally {
  if (Test-Path $tempKs) { Remove-Item $tempKs -Force }
}

Write-Host '=== 3. Verify 3 APK badges, signatures & SHA-256 ==='
foreach ($p in @($debugApk, $unsignedApk, $signedApk)) {
  $fi = Get-Item $p
  $h = (Get-FileHash $p -Algorithm SHA256).Hash.ToLower()
  $badge = (& $aapt2 dump badging $p | Select-String -Pattern "^package:|^application-debuggable" | ForEach-Object { $_.Line }) -join ' | '
  Write-Host "APK: $($fi.FullName) | $($fi.Length) B | sha256=$h | $badge"
}
$ErrorActionPreference = 'Continue'
Write-Host '--- apksigner verify unsigned ---'
& $apksigner verify --print-certs $unsignedApk 2>&1 | Select-Object -First 3
Write-Host '--- apksigner verify temp-signed ---'
& $apksigner verify --print-certs $signedApk 2>&1 | Select-Object -First 6
$ErrorActionPreference = 'Stop'
Write-Host "TEMP_KS_EXISTS: $(Test-Path $tempKs)"

Write-Host '=== 4. Unit test totals (deduplicated) ==='
$utotal = 0; $ufail = 0; $uerr = 0; $uskip = 0; $usuites = 0
Get-ChildItem -Path $repo -Recurse -Filter 'TEST-*.xml' | Where-Object { $_.FullName -match '\\test-results\\' -and $_.FullName -notmatch 'testReleaseUnitTest' } | ForEach-Object {
  [xml]$doc = Get-Content $_.FullName -Encoding UTF8
  $s = $doc.testsuite
  $usuites++
  $utotal += [int]$s.tests; $ufail += [int]$s.failures; $uerr += [int]$s.errors; $uskip += [int]$s.skipped
}
Write-Host "UNIT_SUMMARY: suites=$usuites tests=$utotal failures=$ufail errors=$uerr skipped=$uskip"
Write-Host '--- Lint report ---'
Get-Content (Join-Path $repo 'app\build\reports\lint-results-debug.txt')

$mockProc = $null
$emuProc = $null
try {
  Write-Host '=== 5. Isolated emulator Gap-2 strict verification ==='
  $mockProc = Start-Process -FilePath 'python' -ArgumentList @($mockScript) -PassThru -WindowStyle Hidden
  $ready = $false
  for ($i = 0; $i -lt 20; $i++) {
    try {
      Invoke-RestMethod -Uri 'http://127.0.0.1:21080' -TimeoutSec 2 | Out-Null
      $ready = $true; break
    } catch { Start-Sleep -Milliseconds 500 }
  }
  if (-not $ready) { throw 'Mock server failed to start' }

  $emuProc = Start-Process -FilePath $emu -ArgumentList @('-avd','zmail_api34','-port','5580','-read-only','-no-snapshot','-no-window','-no-audio','-no-boot-anim') -PassThru -WindowStyle Hidden
  & $adb -s emulator-5580 wait-for-device
  $booted = $false
  for ($i = 0; $i -lt 120; $i++) {
    $bc = (& $adb -s emulator-5580 shell getprop sys.boot_completed 2>$null) -join ''
    if ($bc.Trim() -eq '1') { $booted = $true; break }
    Start-Sleep -Seconds 2
  }
  if (-not $booted) { throw 'emulator-5580 boot timeout' }
  Start-Sleep -Seconds 3
  & $adb -s emulator-5580 shell wm dismiss-keyguard | Out-Null
  & $adb -s emulator-5580 shell settings put global window_animation_scale 0 | Out-Null
  & $adb -s emulator-5580 shell settings put global transition_animation_scale 0 | Out-Null
  & $adb -s emulator-5580 shell settings put global animator_duration_scale 0 | Out-Null
  & $adb -s emulator-5580 reverse tcp:21143 tcp:21143 | Out-Null
  & $adb -s emulator-5580 reverse tcp:21025 tcp:21025 | Out-Null
  $ErrorActionPreference = 'Continue'
  & $adb -s emulator-5580 install -r $signedApk | Out-Null
  if ($LASTEXITCODE -ne 0) {
    & $adb -s emulator-5580 uninstall com.zmail.app | Out-Null
    & $adb -s emulator-5580 install $signedApk | Out-Host
  }
  $ErrorActionPreference = 'Stop'

  python $runner
  if ($LASTEXITCODE -ne 0) { throw "run_040_final_gaps.py exited with $LASTEXITCODE" }
} finally {
  Write-Host '=== Cleaning up ==='
  $ErrorActionPreference = 'Continue'
  & $adb -s emulator-5580 reverse --remove-all 2>$null | Out-Null
  & $adb -s emulator-5580 emu kill 2>$null | Out-Null
  Start-Sleep -Seconds 3
  if ($emuProc -and -not $emuProc.HasExited) { Stop-Process -Id $emuProc.Id -Force -ErrorAction SilentlyContinue }
  if ($mockProc -and -not $mockProc.HasExited) { Stop-Process -Id $mockProc.Id -Force -ErrorAction SilentlyContinue }
  Start-Sleep -Seconds 2
  & $adb devices -l
}
