param([switch]$SkipInstrumented)
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = Join-Path $HOME '.jdks\temurin-17'
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_SERIAL = 'emulator-5580'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$gradle = Join-Path $HOME '.gradle\bootstrap\gradle-8.11.1\bin\gradle.bat'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$emu = Join-Path $env:ANDROID_HOME 'emulator\emulator.exe'
$repo = (Resolve-Path (Join-Path $PSScriptRoot "../..")).Path
$apk = Join-Path $env:TEMP 'zmail-0.4.0-temp-test-signing\Mailtavi-lite-0.4.0-TEMP-TEST-SIGNED.apk'
$mockScript = Join-Path $repo 'scripts\regression\mock_mail_fault_server.py'
$runner = Join-Path $repo 'scripts\regression\run_040_acceptance.py'

$mockProc = $null
$emuProc = $null
try {
  Write-Host '=== Starting mock fault server ==='
  $mockProc = Start-Process -FilePath 'python' -ArgumentList @($mockScript) -PassThru -WindowStyle Hidden
  $ready = $false
  for ($i = 0; $i -lt 20; $i++) {
    try {
      Invoke-RestMethod -Uri 'http://127.0.0.1:21080' -TimeoutSec 2 | Out-Null
      $ready = $true
      break
    } catch {
      Start-Sleep -Milliseconds 500
    }
  }
  if (-not $ready) { throw 'Mock server failed to start' }
  Write-Host "Mock ready PID=$($mockProc.Id)"

  Write-Host '=== Starting isolated emulator-5580 ==='
  $emuProc = Start-Process -FilePath $emu -ArgumentList @('-avd','zmail_api34','-port','5580','-read-only','-no-snapshot','-no-window','-no-audio','-no-boot-anim') -PassThru -WindowStyle Hidden
  Write-Host "Emulator PID=$($emuProc.Id)"
  & $adb -s emulator-5580 wait-for-device
  $booted = $false
  for ($i = 0; $i -lt 120; $i++) {
    $bc = (& $adb -s emulator-5580 shell getprop sys.boot_completed 2>$null) -join ''
    if ($bc.Trim() -eq '1') {
      $booted = $true
      break
    }
    Start-Sleep -Seconds 2
  }
  if (-not $booted) { throw 'emulator-5580 boot timeout' }
  Write-Host 'Emulator booted!'
  Start-Sleep -Seconds 3
  & $adb -s emulator-5580 shell wm dismiss-keyguard | Out-Null
  & $adb -s emulator-5580 shell settings put global window_animation_scale 0 | Out-Null
  & $adb -s emulator-5580 shell settings put global transition_animation_scale 0 | Out-Null
  & $adb -s emulator-5580 shell settings put global animator_duration_scale 0 | Out-Null

  if (-not $SkipInstrumented) {
    Write-Host '=== Running instrumented tests (core:storage + core:sync) ==='
    Set-Location $repo
    & $gradle :core:storage:connectedDebugAndroidTest :core:sync:connectedDebugAndroidTest --offline
    if ($LASTEXITCODE -ne 0) { throw "connectedDebugAndroidTest failed with $LASTEXITCODE" }

    Write-Host '=== Instrumented test cases ==='
    $itotal = 0; $ifail = 0; $ierr = 0; $iskip = 0
    Get-ChildItem -Path $repo -Recurse -Filter 'TEST-*.xml' | Where-Object { $_.FullName -match 'androidTest-results' } | ForEach-Object {
      [xml]$doc = Get-Content $_.FullName -Encoding UTF8
      $s = $doc.testsuite
      $itotal += [int]$s.tests; $ifail += [int]$s.failures; $ierr += [int]$s.errors; $iskip += [int]$s.skipped
      $s.testcase | ForEach-Object { Write-Host "  - $($_.classname)#$($_.name) ($($_.time)s)" }
    }
    Write-Host "INSTRUMENTED_SUMMARY: tests=$itotal failures=$ifail errors=$ierr skipped=$iskip"
  }

  Write-Host '=== Installing fresh temp-signed 0.4.0 Release APK ==='
  & $adb -s emulator-5580 reverse tcp:21143 tcp:21143 | Out-Null
  & $adb -s emulator-5580 reverse tcp:21025 tcp:21025 | Out-Null
  $ErrorActionPreference = 'Continue'
  & $adb -s emulator-5580 install -r $apk | Out-Null
  if ($LASTEXITCODE -ne 0) {
    & $adb -s emulator-5580 uninstall com.zmail.app | Out-Null
    & $adb -s emulator-5580 install $apk | Out-Host
  }
  $ErrorActionPreference = 'Stop'

  Write-Host '=== Running run_040_acceptance.py ==='
  python $runner
  if ($LASTEXITCODE -ne 0) { throw "run_040_acceptance.py exited with $LASTEXITCODE" }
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
