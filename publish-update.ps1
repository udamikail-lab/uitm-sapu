$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$gradlePath = Join-Path $PSScriptRoot 'app\build.gradle'
$gradle = Get-Content -LiteralPath $gradlePath -Raw
$match = [regex]::Match($gradle, 'versionCode\s+(\d+)')
if (-not $match.Success) { throw 'versionCode not found' }
$next = [int]$match.Groups[1].Value + 1
$gradle = [regex]::Replace($gradle, 'versionCode\s+\d+', "versionCode $next", 1)
$gradle = [regex]::Replace($gradle, 'versionName\s+"[^"]+"', "versionName `"1.$next`"", 1)
[System.IO.File]::WriteAllText($gradlePath, $gradle, [System.Text.UTF8Encoding]::new($false))
& (Join-Path $PSScriptRoot 'build-release.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Build failed; update was not published' }
python (Join-Path $PSScriptRoot 'publish-test-apk.py') --require-update
if ($LASTEXITCODE -ne 0) { throw 'Publication failed; inspect output before retrying' }
