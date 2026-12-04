param(
    [Parameter(Mandatory)] [string]$PreviousApk,
    [Parameter(Mandatory)] [string]$KeyStore,
    [Parameter(Mandatory)] [string]$ProtectedPassword,
    [Parameter(Mandatory)] [string]$OutputApk,
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
if ($env:NUVIOTRLNS_FAMILY_ORIGIN -notmatch '^https://[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$') {
    throw 'NUVIOTRLNS_FAMILY_ORIGIN ayarına ortak HTTPS Worker kökenini girin.'
}
if (Test-Path -LiteralPath $OutputApk) { throw 'Çıktı dosyası zaten mevcut.' }

$previous = (Resolve-Path -LiteralPath $PreviousApk).Path
$store = (Resolve-Path -LiteralPath $KeyStore).Path
$password = ConvertTo-SecureString (Get-Content -LiteralPath $ProtectedPassword -Raw).Trim()
$output = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
$sdk = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$verifier = Join-Path $sdk 'apksigner.bat'
$aapt = Join-Path $sdk 'aapt2.exe'

function Get-Certificate([string]$apk) {
    $signer = & $verifier verify --print-certs $apk | Select-String '^Signer #1 certificate SHA-256 digest:'
    if ($LASTEXITCODE -ne 0 -or @($signer).Count -ne 1) { throw 'APK sertifikası doğrulanamadı.' }
    return $signer.Line
}

$oldCertificate = Get-Certificate $previous
$repo = Split-Path $PSScriptRoot -Parent
Push-Location $repo
try {
    & node android-mobile/prepare.mjs --production
    if ($LASTEXITCODE -ne 0) { throw 'Geçiş kaynağı hazırlanamadı.' }
    $target = Join-Path $repo '.android-build/mobile-prod'
    $flags = @('--no-configuration-cache', '--max-workers=2', '-Pnuvio.android.distribution=full',
        '-Pnuvio.ios.distribution=appstore', '-Pnuviotrlns.localUpgradeCandidate=true', ':androidApp:assembleFullRelease')
    if ($Offline) { $flags = @('--offline') + $flags }
    Push-Location $target
    try {
        & .\gradlew.bat @flags
        if ($LASTEXITCODE -ne 0) { throw 'Geçiş APK derlemesi başarısız.' }
    } finally { Pop-Location }

    $built = Join-Path $target 'androidApp/build/outputs/apk/full/release/androidApp-full-release-unsigned.apk'
    if (!(Test-Path -LiteralPath $built)) { throw 'İmzalanmamış APK bulunamadı.' }
    $staged = Join-Path (Split-Path $output -Parent) ("." + [Guid]::NewGuid() + ".apk")
    try {
        $env:NUVIOTRLNS_MOBILE_SIGN_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
        & $verifier sign --ks $store --ks-key-alias nuviotrlns --ks-pass env:NUVIOTRLNS_MOBILE_SIGN_PASSWORD --out $staged $built
        if ($LASTEXITCODE -ne 0) { throw 'APK imzalanamadı.' }
        if ((Get-Certificate $staged) -cne $oldCertificate) { throw 'APK sertifikası önceki sürümle uyuşmuyor.' }
        $badging = & $aapt dump badging $staged | Select-String '^package:'
        if ($LASTEXITCODE -ne 0 -or $badging.Line -notmatch "name='org\.nuviotrlns\.phone' versionCode='13' versionName='0\.2\.0'") {
            throw 'APK paket kimliği veya sürümü beklenen değerle uyuşmuyor.'
        }
        Move-Item -LiteralPath $staged -Destination $output
        Get-Item -LiteralPath $output | Select-Object Name, Length
    } finally {
        Remove-Item Env:NUVIOTRLNS_MOBILE_SIGN_PASSWORD -ErrorAction SilentlyContinue
        if (Test-Path -LiteralPath $staged) { Remove-Item -LiteralPath $staged }
        if (Test-Path -LiteralPath "$staged.idsig") { Remove-Item -LiteralPath "$staged.idsig" }
    }
} finally { Pop-Location }
