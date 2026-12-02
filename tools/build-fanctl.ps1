#requires -Version 5.1
<#
.SYNOPSIS
    Builds, aligns and signs the Aluro Fan APK without Gradle.

.DESCRIPTION
    Reproducible F1 skeleton build:
      aapt2 compile -> aapt2 link -> javac (--release 8) -> d8 ->
      classes.dex into the base APK -> zipalign -> apksigner (v2 + v3).

    Signing policy:
      * Release keystore path: $env:ALURO_FANCTL_KEYSTORE, or
        $env:USERPROFILE\.aluro\aluro-fanctl-release.keystore by default.
      * Credentials are read from a .env file next to the keystore:
        <keystore>.env or <keystore directory>\.env, keys:
          ALURO_FANCTL_KEY_ALIAS
          ALURO_FANCTL_STORE_PASS
          ALURO_FANCTL_KEY_PASS
      * If the release keystore does not exist and -CreateReleaseKey is not
        given, a throwaway debug key is generated under build\ and the APK is
        signed with it after a loud warning. It is never uploaded.
      * With -CreateReleaseKey a permanent release keystore plus its .env file
        are generated outside the repository. Existing keys are never
        overwritten.

.PARAMETER Clean
    Remove build\ before the build. Defaults to $true. Use -Clean:$false to keep
    previous intermediate files.

.PARAMETER OutDir
    Output directory for com.aluro.fanctl.apk. Relative paths resolve against the
    repository root. Defaults to out.

.PARAMETER VersionCode
    Integer version code. Defaults to the value extracted from the manifest.

.PARAMETER VersionName
    Version name. Defaults to the value extracted from the manifest.

.PARAMETER CreateReleaseKey
    Generate the permanent release keystore and its .env file when missing.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-fanctl.ps1

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-fanctl.ps1 -CreateReleaseKey
#>
[CmdletBinding()]
param(
    [bool]$Clean = $true,
    [string]$OutDir = 'out',
    [int]$VersionCode = 0,
    [string]$VersionName = '',
    [switch]$CreateReleaseKey
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)

$AppDir = Join-Path $RepoRoot 'app'
$ManifestPath = Join-Path $AppDir 'AndroidManifest.xml'
$ResDir = Join-Path $AppDir 'res'
$SrcDir = Join-Path $AppDir 'src'
$BuildDir = Join-Path $RepoRoot 'build'

$MinSdk = 29
$TargetSdk = 29
$PackageName = 'com.aluro.fanctl'
$ApkFileName = 'com.aluro.fanctl.apk'

function Write-Step {
    param([string]$Message)
    Write-Output ''
    Write-Output ("== {0}" -f $Message)
}

function Invoke-Native {
    param(
        [string]$FilePath,
        [string[]]$Arguments
    )
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $FilePath @Arguments
        $code = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    return [int]$code
}

function Invoke-Capture {
    param(
        [string]$FilePath,
        [string[]]$Arguments
    )
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $lines = @(& $FilePath @Arguments 2>&1 | ForEach-Object { $_.ToString() })
        $code = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    return [pscustomobject]@{
        ExitCode = [int]$code
        Lines    = $lines
    }
}

function Invoke-Checked {
    param(
        [string]$Label,
        [string]$FilePath,
        [string[]]$Arguments
    )
    $code = Invoke-Native -FilePath $FilePath -Arguments $Arguments
    if ($code -ne 0) {
        throw ("{0} failed with exit code {1}." -f $Label, $code)
    }
}

function Get-ChildItemSafe {
    param([string]$Path, [string]$Filter)
    if (-not (Test-Path -LiteralPath $Path -PathType Container)) {
        return @()
    }
    return @(Get-ChildItem -LiteralPath $Path -Recurse -File -Filter $Filter -ErrorAction SilentlyContinue)
}

function Resolve-JavaHome {
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return [System.IO.Path]::GetFullPath($env:JAVA_HOME)
        }
    }
    $javaCommand = Get-Command 'java.exe' -ErrorAction SilentlyContinue
    if (-not $javaCommand) {
        return $null
    }
    $result = Invoke-Capture -FilePath $javaCommand.Source -Arguments @('-XshowSettings:properties', '-version')
    foreach ($line in $result.Lines) {
        if ($line -match '^\s*java\.home\s*=\s*(.+?)\s*$') {
            return $Matches[1]
        }
    }
    return $null
}

function Resolve-Keytool {
    param([string]$JavaHome)
    $candidates = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidates.Add((Join-Path $env:JAVA_HOME 'bin\keytool.exe'))
    }
    if (-not [string]::IsNullOrWhiteSpace($JavaHome)) {
        $candidates.Add((Join-Path $JavaHome 'bin\keytool.exe'))
    }
    $pathCommand = Get-Command 'keytool.exe' -ErrorAction SilentlyContinue
    if ($pathCommand) {
        $candidates.Add($pathCommand.Source)
    }
    $programFilesJava = Join-Path $env:ProgramFiles 'Java'
    if (Test-Path -LiteralPath $programFilesJava -PathType Container) {
        $jdks = Get-ChildItem -LiteralPath $programFilesJava -Directory -Filter 'jdk-*' -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending
        foreach ($jdk in $jdks) {
            $candidates.Add((Join-Path $jdk.FullName 'bin\keytool.exe'))
        }
    }
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return $candidate
        }
    }
    return $null
}

function Resolve-Jar {
    param([string]$JavaHome)
    $candidates = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($JavaHome)) {
        $candidates.Add((Join-Path $JavaHome 'bin\jar.exe'))
    }
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidates.Add((Join-Path $env:JAVA_HOME 'bin\jar.exe'))
    }
    $pathCommand = Get-Command 'jar.exe' -ErrorAction SilentlyContinue
    if ($pathCommand) {
        $candidates.Add($pathCommand.Source)
    }
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return $candidate
        }
    }
    return $null
}

function Resolve-AndroidSdk {
    $sdk = $env:ANDROID_HOME
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        $sdk = $env:ANDROID_SDK_ROOT
    }
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        throw 'ANDROID_HOME (or ANDROID_SDK_ROOT) is not set. Point it at the Android SDK directory.'
    }
    if (-not (Test-Path -LiteralPath $sdk -PathType Container)) {
        throw ("Android SDK directory not found: {0}" -f $sdk)
    }
    return [System.IO.Path]::GetFullPath($sdk)
}

function Resolve-AndroidJar {
    param([string]$SdkRoot)
    $platformsDir = Join-Path $SdkRoot 'platforms'
    $preferred = Join-Path $platformsDir 'android-33\android.jar'
    if (Test-Path -LiteralPath $preferred -PathType Leaf) {
        return $preferred
    }
    $candidates = @()
    if (Test-Path -LiteralPath $platformsDir -PathType Container) {
        $candidates = @(Get-ChildItem -LiteralPath $platformsDir -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            ForEach-Object { Join-Path $_.FullName 'android.jar' } |
            Where-Object { Test-Path -LiteralPath $_ -PathType Leaf })
    }
    if ($candidates.Count -eq 0) {
        throw ("No android.jar found under {0}\platforms. Install an Android platform." -f $SdkRoot)
    }
    return @($candidates)[0]
}

function Resolve-BuildTools {
    param([string]$SdkRoot)
    $buildToolsRoot = Join-Path $SdkRoot 'build-tools'
    if (-not (Test-Path -LiteralPath $buildToolsRoot -PathType Container)) {
        throw ("No build-tools directory under {0}." -f $SdkRoot)
    }
    $required = @('aapt2.exe', 'd8.bat', 'zipalign.exe', 'apksigner.bat')
    $versionDirs = @(Get-ChildItem -LiteralPath $buildToolsRoot -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending)
    $preferred = @($versionDirs | Where-Object { $_.Name -eq '34.0.0' })
    $ordered = New-Object System.Collections.Generic.List[object]
    foreach ($dir in $preferred) { $ordered.Add($dir) }
    foreach ($dir in $versionDirs) {
        if ($dir.Name -ne '34.0.0') { $ordered.Add($dir) }
    }
    foreach ($dir in $ordered) {
        $complete = $true
        foreach ($tool in $required) {
            if (-not (Test-Path -LiteralPath (Join-Path $dir.FullName $tool) -PathType Leaf)) {
                $complete = $false
                break
            }
        }
        if ($complete) {
            return $dir.FullName
        }
    }
    throw ("No build-tools installation with aapt2.exe, d8.bat, zipalign.exe and apksigner.bat was found under {0}." -f $buildToolsRoot)
}

function Get-ManifestValue {
    param(
        [string]$Text,
        [string]$Pattern,
        [string]$Label
    )
    $match = [regex]::Match($Text, $Pattern)
    if (-not $match.Success) {
        throw ("Cannot extract {0} from app\AndroidManifest.xml." -f $Label)
    }
    return $match.Groups[1].Value
}

function New-RandomSecret {
    param([int]$Length)
    $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
    $bytes = New-Object byte[] $Length
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $generator.GetBytes($bytes)
    $generator.Dispose()
    $builder = New-Object System.Text.StringBuilder
    foreach ($value in $bytes) {
        [void]$builder.Append($alphabet[$value % $alphabet.Length])
    }
    return $builder.ToString()
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Content)
    $encoding = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Content, $encoding)
}

function Read-DotEnvFile {
    param([string]$Path)
    $values = @{}
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith('#')) {
            continue
        }
        $separator = $trimmed.IndexOf('=')
        if ($separator -lt 1) {
            continue
        }
        $key = $trimmed.Substring(0, $separator).Trim()
        $value = $trimmed.Substring($separator + 1).Trim()
        if ($value.Length -ge 2) {
            $quoted = ($value.StartsWith('"') -and $value.EndsWith('"')) -or
                      ($value.StartsWith("'") -and $value.EndsWith("'"))
            if ($quoted) {
                $value = $value.Substring(1, $value.Length - 2)
            }
        }
        $values[$key] = $value
    }
    return $values
}

function Read-SigningConfig {
    param([string]$KeystorePath)
    $directory = Split-Path -Parent $KeystorePath
    $candidates = @(
        ($KeystorePath + '.env'),
        (Join-Path $directory '.env')
    )
    foreach ($candidate in $candidates) {
        if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) {
            continue
        }
        $values = Read-DotEnvFile -Path $candidate
        if (-not $values.ContainsKey('ALURO_FANCTL_KEY_ALIAS')) {
            continue
        }
        foreach ($required in @('ALURO_FANCTL_KEY_ALIAS', 'ALURO_FANCTL_STORE_PASS', 'ALURO_FANCTL_KEY_PASS')) {
            if (-not $values.ContainsKey($required) -or [string]::IsNullOrWhiteSpace($values[$required])) {
                throw ("Signing environment file {0} is missing {1}." -f $candidate, $required)
            }
        }
        return [pscustomobject]@{
            KeystorePath = $KeystorePath
            Alias        = $values['ALURO_FANCTL_KEY_ALIAS']
            StorePass    = $values['ALURO_FANCTL_STORE_PASS']
            KeyPass      = $values['ALURO_FANCTL_KEY_PASS']
            EnvPath      = $candidate
            IsDebug      = $false
        }
    }
    return $null
}

function Write-SigningEnvFile {
    param(
        [string]$Path,
        [string]$Alias,
        [string]$StorePass,
        [string]$KeyPass
    )
    $lines = @(
        '# Aluro Fan release signing credentials. Keep this file private.',
        '# Read by tools/build-fanctl.ps1. Never commit it to a repository.',
        ('ALURO_FANCTL_KEY_ALIAS=' + $Alias),
        ('ALURO_FANCTL_STORE_PASS=' + $StorePass),
        ('ALURO_FANCTL_KEY_PASS=' + $KeyPass)
    )
    Write-Utf8NoBom -Path $Path -Content (($lines -join [Environment]::NewLine) + [Environment]::NewLine)
}

# ---------------------------------------------------------------------------
# Environment and tool discovery
# ---------------------------------------------------------------------------

if (-not (Test-Path -LiteralPath $ManifestPath -PathType Leaf)) {
    throw ("AndroidManifest.xml not found at {0}" -f $ManifestPath)
}
if (-not (Test-Path -LiteralPath $ResDir -PathType Container)) {
    throw ("Resource directory not found at {0}" -f $ResDir)
}
if (-not (Test-Path -LiteralPath $SrcDir -PathType Container)) {
    throw ("Source directory not found at {0}" -f $SrcDir)
}

$javaCommand = Get-Command 'java.exe' -ErrorAction SilentlyContinue
$javacCommand = Get-Command 'javac.exe' -ErrorAction SilentlyContinue
if (-not $javaCommand) { throw 'java.exe was not found on PATH.' }
if (-not $javacCommand) { throw 'javac.exe was not found on PATH.' }
$javaExe = $javaCommand.Source
$javacExe = $javacCommand.Source

$javaHome = Resolve-JavaHome
$keytoolExe = Resolve-Keytool -JavaHome $javaHome
$jarExe = Resolve-Jar -JavaHome $javaHome
if (-not $keytoolExe) { throw 'keytool.exe was not found. Install a JDK and/or set JAVA_HOME.' }
if (-not $jarExe) { throw 'jar.exe was not found. Install a JDK.' }

$sdkRoot = Resolve-AndroidSdk
$androidJar = Resolve-AndroidJar -SdkRoot $sdkRoot
$buildToolsDir = Resolve-BuildTools -SdkRoot $sdkRoot
$aapt2 = Join-Path $buildToolsDir 'aapt2.exe'
$d8 = Join-Path $buildToolsDir 'd8.bat'
$zipAlign = Join-Path $buildToolsDir 'zipalign.exe'
$apkSigner = Join-Path $buildToolsDir 'apksigner.bat'

$manifestText = [System.IO.File]::ReadAllText($ManifestPath)
if ($manifestText -notmatch ('package="' + [regex]::Escape($PackageName) + '"')) {
    throw ("app\AndroidManifest.xml does not declare package={0}." -f $PackageName)
}
if ($VersionCode -le 0) {
    $VersionCode = [int](Get-ManifestValue -Text $manifestText -Pattern 'android:versionCode\s*=\s*"(\d+)"' -Label 'versionCode')
}
if ([string]::IsNullOrWhiteSpace($VersionName)) {
    $VersionName = Get-ManifestValue -Text $manifestText -Pattern 'android:versionName\s*=\s*"([^"]+)"' -Label 'versionName'
}
if ($VersionCode -le 0) { throw 'VersionCode must be a positive integer.' }

if ([string]::IsNullOrWhiteSpace($OutDir)) {
    throw 'OutDir must not be empty.'
}
if (-not [System.IO.Path]::IsPathRooted($OutDir)) {
    $OutDir = Join-Path $RepoRoot $OutDir
}
$OutDir = [System.IO.Path]::GetFullPath($OutDir)
$ApkPath = Join-Path $OutDir $ApkFileName

Write-Output '=== Aluro Fan build ==='
Write-Output ("Repository  : {0}" -f $RepoRoot)
Write-Output ("Java        : {0}" -f $javaExe)
Write-Output ("javac       : {0}" -f $javacExe)
Write-Output ("Android SDK : {0}" -f $sdkRoot)
Write-Output ("android.jar : {0}" -f $androidJar)
Write-Output ("build-tools : {0}" -f $buildToolsDir)
Write-Output ("Version     : {0} ({1})" -f $VersionCode, $VersionName)
Write-Output ("Output      : {0}" -f $ApkPath)

# ---------------------------------------------------------------------------
# Clean workspace
# ---------------------------------------------------------------------------

if ($Clean -and (Test-Path -LiteralPath $BuildDir)) {
    $resolvedBuild = (Resolve-Path -LiteralPath $BuildDir).Path
    $expectedBuild = [System.IO.Path]::GetFullPath($BuildDir)
    $repoPrefix = $RepoRoot.TrimEnd('\') + '\'
    if ($resolvedBuild -ne $expectedBuild -or -not $resolvedBuild.StartsWith($repoPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw ("Refusing to remove unexpected build directory: {0}" -f $resolvedBuild)
    }
    Remove-Item -LiteralPath $BuildDir -Recurse -Force
}

$genDir = Join-Path $BuildDir 'gen'
$classesDir = Join-Path $BuildDir 'classes'
$dexDir = Join-Path $BuildDir 'dex'
$apkDir = Join-Path $BuildDir 'apk'
foreach ($directory in @($BuildDir, $genDir, $classesDir, $dexDir, $apkDir, $OutDir)) {
    if (-not (Test-Path -LiteralPath $directory -PathType Container)) {
        New-Item -ItemType Directory -Force -Path $directory | Out-Null
    }
}

# ---------------------------------------------------------------------------
# Resources
# ---------------------------------------------------------------------------

Write-Step '1/7 aapt2 compile'
$compiledResources = Join-Path $BuildDir 'resources.zip'
Invoke-Checked -Label 'aapt2 compile' -FilePath $aapt2 -Arguments @(
    'compile', '--dir', $ResDir, '-o', $compiledResources
)
if (-not (Test-Path -LiteralPath $compiledResources -PathType Leaf)) {
    throw ("aapt2 compile did not produce {0}." -f $compiledResources)
}

Write-Step '2/7 aapt2 link (manifest + resources + R.java)'
$baseApk = Join-Path $apkDir 'base.apk'
Invoke-Checked -Label 'aapt2 link' -FilePath $aapt2 -Arguments @(
    'link',
    '-o', $baseApk,
    '-I', $androidJar,
    '--manifest', $ManifestPath,
    '--java', $genDir,
    '--min-sdk-version', [string]$MinSdk,
    '--target-sdk-version', [string]$TargetSdk,
    '--version-code', [string]$VersionCode,
    '--version-name', $VersionName,
    '--replace-version',
    '--auto-add-overlay',
    $compiledResources
)
if (-not (Test-Path -LiteralPath $baseApk -PathType Leaf)) {
    throw ("aapt2 link did not produce {0}." -f $baseApk)
}

# ---------------------------------------------------------------------------
# Java compilation
# ---------------------------------------------------------------------------

Write-Step '3/7 javac --release 8'
$javaSources = New-Object System.Collections.Generic.List[string]
foreach ($source in (Get-ChildItemSafe -Path $SrcDir -Filter '*.java')) {
    $javaSources.Add($source.FullName)
}
foreach ($source in (Get-ChildItemSafe -Path $genDir -Filter '*.java')) {
    $javaSources.Add($source.FullName)
}
if ($javaSources.Count -eq 0) {
    throw 'No Java sources were found for compilation.'
}
# -parameters is required by the bundled d8 8.2.2: enum constructors compiled
# by newer javac carry a mandated MethodParameters entry with no name, and d8
# crashes on that null name while creating the dex file.
$javacArguments = @(
    '--release', '8',
    '-parameters',
    '-encoding', 'UTF-8',
    '-Xlint:-options',
    '-classpath', $androidJar,
    '-d', $classesDir
)
$javacArguments += $javaSources.ToArray()
Invoke-Checked -Label 'javac' -FilePath $javacExe -Arguments $javacArguments

# ---------------------------------------------------------------------------
# Dex
# ---------------------------------------------------------------------------

Write-Step '4/7 jar + d8 (classes.dex)'
$classesJar = Join-Path $BuildDir 'classes.jar'
Invoke-Checked -Label 'jar (classes)' -FilePath $jarExe -Arguments @(
    'cf', $classesJar, '-C', $classesDir, '.'
)
Invoke-Checked -Label 'd8' -FilePath $d8 -Arguments @(
    '--min-api', [string]$MinSdk,
    '--lib', $androidJar,
    '--output', $dexDir,
    $classesJar
)
$dexFile = Join-Path $dexDir 'classes.dex'
if (-not (Test-Path -LiteralPath $dexFile -PathType Leaf)) {
    throw ("d8 did not produce {0}." -f $dexFile)
}

# ---------------------------------------------------------------------------
# Package
# ---------------------------------------------------------------------------

Write-Step '5/7 add classes.dex to the APK'
Invoke-Checked -Label 'jar (dex)' -FilePath $jarExe -Arguments @(
    'uf', $baseApk, '-C', $dexDir, 'classes.dex'
)
$entryCheck = Invoke-Capture -FilePath $jarExe -Arguments @('tf', $baseApk)
if ($entryCheck.ExitCode -ne 0) {
    throw ("jar tf failed with exit code {0}." -f $entryCheck.ExitCode)
}
if (-not ($entryCheck.Lines -contains 'classes.dex')) {
    throw 'classes.dex was not added to the base APK.'
}

Write-Step '6/7 zipalign -f 4'
$alignedApk = Join-Path $apkDir 'aligned.apk'
if (Test-Path -LiteralPath $alignedApk -PathType Leaf) {
    Remove-Item -LiteralPath $alignedApk -Force
}
Invoke-Checked -Label 'zipalign' -FilePath $zipAlign -Arguments @(
    '-f', '4', $baseApk, $alignedApk
)
if (-not (Test-Path -LiteralPath $alignedApk -PathType Leaf)) {
    throw ("zipalign did not produce {0}." -f $alignedApk)
}

# ---------------------------------------------------------------------------
# Signing
# ---------------------------------------------------------------------------

Write-Step '7/7 apksigner (v2 + v3)'

if ([string]::IsNullOrWhiteSpace($env:USERPROFILE)) {
    throw 'USERPROFILE is not set; cannot resolve the default keystore location.'
}
$defaultKeystore = Join-Path $env:USERPROFILE '.aluro\aluro-fanctl-release.keystore'
if (-not [string]::IsNullOrWhiteSpace($env:ALURO_FANCTL_KEYSTORE)) {
    $releaseKeystore = $env:ALURO_FANCTL_KEYSTORE
    if (-not [System.IO.Path]::IsPathRooted($releaseKeystore)) {
        $releaseKeystore = Join-Path $RepoRoot $releaseKeystore
    }
    $releaseKeystore = [System.IO.Path]::GetFullPath($releaseKeystore)
} else {
    $releaseKeystore = [System.IO.Path]::GetFullPath($defaultKeystore)
}

$signingConfig = $null
if ($CreateReleaseKey) {
    if (Test-Path -LiteralPath $releaseKeystore -PathType Leaf) {
        $existing = Read-SigningConfig -KeystorePath $releaseKeystore
        if (-not $existing) {
            throw ("A release keystore already exists at {0} but no matching .env file was found. Refusing to overwrite the key. Restore the .env file or choose a different ALURO_FANCTL_KEYSTORE." -f $releaseKeystore)
        }
        $signingConfig = $existing
        Write-Output ("Reusing existing release keystore: {0}" -f $releaseKeystore)
        Write-Output ("Signing credentials           : {0}" -f $existing.EnvPath)
    } else {
        $keyDirectory = Split-Path -Parent $releaseKeystore
        if (-not (Test-Path -LiteralPath $keyDirectory -PathType Container)) {
            New-Item -ItemType Directory -Force -Path $keyDirectory | Out-Null
        }
        $alias = 'aluro-fanctl'
        $secret = New-RandomSecret -Length 36
        $dname = 'CN=Aluro Fan, OU=Open Source, O=Aluro Fan contributors'
        Write-Output ("Creating release keystore     : {0}" -f $releaseKeystore)
        Invoke-Checked -Label 'keytool -genkeypair' -FilePath $keytoolExe -Arguments @(
            '-genkeypair', '-v',
            '-keystore', $releaseKeystore,
            '-storetype', 'PKCS12',
            '-alias', $alias,
            '-keyalg', 'RSA',
            '-keysize', '4096',
            '-validity', '10000',
            '-storepass', $secret,
            '-keypass', $secret,
            '-dname', $dname
        )
        $envPath = $releaseKeystore + '.env'
        Write-SigningEnvFile -Path $envPath -Alias $alias -StorePass $secret -KeyPass $secret
        $signingConfig = [pscustomobject]@{
            KeystorePath = $releaseKeystore
            Alias        = $alias
            StorePass    = $secret
            KeyPass      = $secret
            EnvPath      = $envPath
            IsDebug      = $false
        }
        Write-Output ("Created signing credentials   : {0}" -f $envPath)
        Write-Output 'Keep the keystore and its .env file private and back them up.'
        Write-Output 'They live outside the repository and are ignored by git if moved inside.'
    }
} elseif (Test-Path -LiteralPath $releaseKeystore -PathType Leaf) {
    $existing = Read-SigningConfig -KeystorePath $releaseKeystore
    if (-not $existing) {
        throw ("Release keystore found at {0} but no signing .env was found. Expected {1}.env or {2}\.env with ALURO_FANCTL_KEY_ALIAS, ALURO_FANCTL_STORE_PASS and ALURO_FANCTL_KEY_PASS. Refusing to silently fall back to a debug key." -f $releaseKeystore, $releaseKeystore, (Split-Path -Parent $releaseKeystore))
    }
    $signingConfig = $existing
} else {
    $debugKeystore = Join-Path $BuildDir 'debug.keystore'
    if (Test-Path -LiteralPath $debugKeystore -PathType Leaf) {
        Remove-Item -LiteralPath $debugKeystore -Force
    }
    Write-Output ("No release keystore found at : {0}" -f $releaseKeystore)
    Write-Output 'Creating a throwaway debug keystore under build\.'
    Invoke-Checked -Label 'keytool -genkeypair (debug)' -FilePath $keytoolExe -Arguments @(
        '-genkeypair', '-v',
        '-keystore', $debugKeystore,
        '-storetype', 'PKCS12',
        '-alias', 'androiddebugkey',
        '-keyalg', 'RSA',
        '-keysize', '2048',
        '-validity', '10000',
        '-storepass', 'android',
        '-keypass', 'android',
        '-dname', 'CN=Android Debug, O=Android, C=US'
    )
    $signingConfig = [pscustomobject]@{
        KeystorePath = $debugKeystore
        Alias        = 'androiddebugkey'
        StorePass    = 'android'
        KeyPass      = 'android'
        EnvPath      = ''
        IsDebug      = $true
    }
    Write-Output ''
    Write-Output 'WARNING: no release keystore was found; the APK will be signed with a'
    Write-Output 'WARNING: throwaway debug key (build\debug.keystore).'
    Write-Output 'WARNING: this APK is for local testing only. Do not distribute it.'
    Write-Output 'WARNING: create a permanent release key with: -CreateReleaseKey'
    Write-Output ''
}

if (Test-Path -LiteralPath $ApkPath -PathType Leaf) {
    Remove-Item -LiteralPath $ApkPath -Force
}

$env:ALURO_SIGN_STORE_PASS = $signingConfig.StorePass
$env:ALURO_SIGN_KEY_PASS = $signingConfig.KeyPass
try {
    Invoke-Checked -Label 'apksigner sign' -FilePath $apkSigner -Arguments @(
        'sign',
        '--ks', $signingConfig.KeystorePath,
        '--ks-key-alias', $signingConfig.Alias,
        '--ks-pass', 'env:ALURO_SIGN_STORE_PASS',
        '--key-pass', 'env:ALURO_SIGN_KEY_PASS',
        '--v1-signing-enabled', 'false',
        '--v2-signing-enabled', 'true',
        '--v3-signing-enabled', 'true',
        '--out', $ApkPath,
        $alignedApk
    )
}
finally {
    Remove-Item Env:\ALURO_SIGN_STORE_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:\ALURO_SIGN_KEY_PASS -ErrorAction SilentlyContinue
}

if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) {
    throw ("apksigner did not produce {0}." -f $ApkPath)
}

# Self-check signatures before declaring success.
#
# apksigner picks the strongest applicable scheme for the APK's own minSdk.
# With minSdk 29 that is v3, so the default verification reports v2 as false
# even when a valid v2 block is present. The v2 block is therefore validated
# separately against API 24, the first platform that understands it.
$verification = Invoke-Capture -FilePath $apkSigner -Arguments @(
    'verify', '--verbose', '--print-certs', $ApkPath
)
if ($verification.ExitCode -ne 0) {
    foreach ($line in $verification.Lines) {
        Write-Output ("    " + $line)
    }
    throw ("apksigner verify failed with exit code {0}." -f $verification.ExitCode)
}
$verifiedV3 = @($verification.Lines | Where-Object { $_ -match 'Verified using v3 scheme .*: true' }).Count -gt 0
if (-not $verifiedV3) {
    foreach ($line in $verification.Lines) {
        Write-Output ("    " + $line)
    }
    throw 'apksigner verify did not confirm the v3 signature for the APK minSdk.'
}

$v2Verification = Invoke-Capture -FilePath $apkSigner -Arguments @(
    'verify', '--verbose', '--min-sdk-version', '24', $ApkPath
)
if ($v2Verification.ExitCode -ne 0) {
    foreach ($line in $v2Verification.Lines) {
        Write-Output ("    " + $line)
    }
    throw ("apksigner verify --min-sdk-version 24 failed with exit code {0}." -f $v2Verification.ExitCode)
}
$verifiedV2 = @($v2Verification.Lines | Where-Object { $_ -match 'Verified using v2 scheme .*: true' }).Count -gt 0
$verifiedV3At24 = @($v2Verification.Lines | Where-Object { $_ -match 'Verified using v3 scheme .*: true' }).Count -gt 0
if (-not $verifiedV2 -or -not $verifiedV3At24) {
    foreach ($line in $v2Verification.Lines) {
        Write-Output ("    " + $line)
    }
    throw 'apksigner could not validate both v2 and v3 signature blocks.'
}

$fileInfo = Get-Item -LiteralPath $ApkPath
$hash = (Get-FileHash -LiteralPath $ApkPath -Algorithm SHA256).Hash

Write-Output ''
Write-Output '=== Build complete ==='
Write-Output ("APK        : {0}" -f $ApkPath)
Write-Output ("Size       : {0} bytes" -f $fileInfo.Length)
Write-Output ("Version    : {0} ({1})" -f $VersionCode, $VersionName)
Write-Output ("Signing    : {0}" -f $(if ($signingConfig.IsDebug) { 'DEBUG (throwaway) key' } else { 'release keystore: ' + $signingConfig.KeystorePath }))
Write-Output 'Schemes    : v2 + v3 signature blocks verified (v3 on API 29+, v2 on API 24-27)'
Write-Output ("SHA-256    : {0}" -f $hash)
Write-Output ''
Write-Output 'Note: apksigner''s default check follows the APK minSdk (29), where Android uses'
Write-Output '      v3 and reports v2 as not applicable. The v2 block was validated above with'
Write-Output '      apksigner verify --min-sdk-version 24.'
if ($signingConfig.IsDebug) {
    Write-Output ''
    Write-Output 'WARNING: DEBUG-SIGNED APK - NOT FOR DISTRIBUTION.'
}
