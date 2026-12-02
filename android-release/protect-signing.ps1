param(
    [Parameter(Mandatory)][ValidateSet('phone','tv')][string]$Platform,
    [Parameter(Mandatory)][string]$SourceStore,
    [Parameter(Mandatory)][string]$InstalledApk,
    [Parameter(Mandatory)][string]$ApksignerJar,
    [Parameter(Mandatory)][string]$PrivateDirectory,
    [string]$Alias = 'androiddebugkey'
)
$ErrorActionPreference = 'Stop'
if (-not $IsWindows -and $PSVersionTable.PSEdition -eq 'Core') { throw 'Bu betik Windows DPAPI gerektirir.' }
if (-not $env:NUVIOTRLNS_IMPORT_STORE_PASSWORD -or -not $env:NUVIOTRLNS_IMPORT_KEY_PASSWORD) {
    throw 'Kaynak anahtar parolaları ortamda bulunamadı.'
}
$inputStore = (Resolve-Path -LiteralPath $SourceStore).Path
$inputApk = (Resolve-Path -LiteralPath $InstalledApk).Path
$signer = (Resolve-Path -LiteralPath $ApksignerJar).Path
$repoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path.TrimEnd('\')
$destination = [IO.Path]::GetFullPath($PrivateDirectory)
if ($destination -eq $repoRoot -or $destination.StartsWith($repoRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'İmza deposu Git çalışma dizini dışında olmalı.'
}
[void](New-Item -ItemType Directory -Force -Path $destination)
$finalStore = Join-Path $destination "$Platform.p12"
$finalPass = Join-Path $destination "$Platform.dpapi"
if ((Test-Path -LiteralPath $finalStore) -or (Test-Path -LiteralPath $finalPass)) { throw 'Korunan imza dosyaları zaten var.' }
$folder = Join-Path $destination ([Guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $folder)
$workingStore = Join-Path $folder 'release.p12'
$workingPass = Join-Path $folder 'release.dpapi'
$bytes = [byte[]]::new(36)
$generator = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $generator.GetBytes($bytes) } finally { $generator.Dispose() }
$env:NUVIOTRLNS_NEW_STORE_PASSWORD = [Convert]::ToBase64String($bytes)
try {
    $old = & java -jar $signer verify --print-certs $inputApk 2>$null
    $oldCert = @($old | Select-String '^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$')
    if ($LASTEXITCODE -or $oldCert.Count -ne 1) { throw 'Mevcut APK sertifikası belirlenemedi.' }
    $expected = $oldCert[0].Matches[0].Groups[1].Value
    $argsImport = @('-importkeystore','-srckeystore',$inputStore,'-srcalias',$Alias,
        '-srcstorepass:env','NUVIOTRLNS_IMPORT_STORE_PASSWORD','-srckeypass:env','NUVIOTRLNS_IMPORT_KEY_PASSWORD',
        '-destkeystore',$workingStore,'-deststoretype','PKCS12','-destalias','nuviotrlns',
        '-deststorepass:env','NUVIOTRLNS_NEW_STORE_PASSWORD','-noprompt')
    & keytool @argsImport *> $null
    if ($LASTEXITCODE) { throw 'Yerel anahtar kopyalanamadı.' }
    $signingCertificate = & keytool -list -v '-J-Duser.language=en' -keystore $workingStore -alias nuviotrlns -storepass:env NUVIOTRLNS_NEW_STORE_PASSWORD 2>$null
    $newCert = @($signingCertificate | Select-String 'SHA256:\s*([0-9A-Fa-f:]{95})')
    if ($LASTEXITCODE -or $newCert.Count -ne 1 -or
        ($newCert[0].Matches[0].Groups[1].Value.Replace(':','').ToLowerInvariant() -ne $expected)) {
        throw 'Korunan anahtar mevcut APK sertifikasıyla eşleşmiyor.'
    }
    ConvertTo-SecureString $env:NUVIOTRLNS_NEW_STORE_PASSWORD -AsPlainText -Force |
        ConvertFrom-SecureString | Set-Content -LiteralPath $workingPass -Encoding ASCII
    if (-not (Test-Path -LiteralPath $workingPass)) { throw 'DPAPI parolası kaydedilemedi.' }
    Move-Item -LiteralPath $workingStore -Destination $finalStore
    Move-Item -LiteralPath $workingPass -Destination $finalPass
    "$Platform mevcut APK sertifikası korunarak yerel imza deposu oluşturuldu."
} finally {
    Remove-Item Env:NUVIOTRLNS_NEW_STORE_PASSWORD -ErrorAction SilentlyContinue
    foreach ($file in @($workingStore,$workingPass)) {
        if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file -Force }
    }
    Remove-Item -LiteralPath $folder -ErrorAction SilentlyContinue
}
