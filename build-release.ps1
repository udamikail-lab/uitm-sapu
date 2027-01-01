$ErrorActionPreference = 'Stop'
$releaseDir = Join-Path $env:LOCALAPPDATA 'UiTMSapu\signing'
$env:SAPU_KEYSTORE_PATH = Join-Path $releaseDir 'uitm-sapu-release.jks'
$secure = Get-Content -LiteralPath (Join-Path $releaseDir 'password.secure') | ConvertTo-SecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $env:SAPU_SIGNING_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    & (Join-Path $PSScriptRoot 'gradlew.bat') -p $PSScriptRoot assembleRelease --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed' }
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    Remove-Item Env:SAPU_SIGNING_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:SAPU_KEYSTORE_PATH -ErrorAction SilentlyContinue
}
