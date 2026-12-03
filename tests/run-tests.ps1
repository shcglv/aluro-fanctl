#requires -Version 5.1
<#
.SYNOPSIS
    Compiles and runs the Aluro Fan JVM test suite without JUnit or Gradle.

.DESCRIPTION
    Compiles every Java source under app/src and every Java source under tests
    into build/test-classes, discovers every class under tests/ that exposes a
    public static void main(String[]) method, runs each one on the local JVM and
    prints PASS/FAIL per class. The script exits with code 0 only when every
    discovered test passes.

    New tests are picked up automatically: add tests/MyThingTest.java with a
    main method (the recommended convention) and it will run on the next
    invocation.

    The Android SDK is required now: the F2 service/Binder sources import
    Android types, and the runner uses aapt2 to generate the real R.java from
    app/res before compiling. Set ANDROID_HOME (or ANDROID_SDK_ROOT) to an SDK
    with platform android-33 and build-tools that contain aapt2.exe.

    Git is required as well: the documentation suite enumerates the repository
    with "git ls-files --cached --others --exclude-standard", so Git and a real
    checkout are needed in addition to the JDK and the Android SDK.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File tests\run-tests.ps1
#>
[CmdletBinding()]
param(
    [string]$RepoRoot = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = Split-Path -Parent $PSScriptRoot
}
if (-not (Test-Path -LiteralPath $RepoRoot -PathType Container)) {
    throw "Repository root not found: $RepoRoot"
}

$appSourceDir = Join-Path $RepoRoot 'app\src'
$testsDir = Join-Path $RepoRoot 'tests'
$buildDir = Join-Path $RepoRoot 'build'
$testClassesDir = Join-Path $buildDir 'test-classes'

function Resolve-AndroidJar {
    $sdk = $env:ANDROID_HOME
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        $sdk = $env:ANDROID_SDK_ROOT
    }
    if ([string]::IsNullOrWhiteSpace($sdk) -or -not (Test-Path -LiteralPath $sdk -PathType Container)) {
        return $null
    }
    $platformsDir = Join-Path $sdk 'platforms'
    if (-not (Test-Path -LiteralPath $platformsDir -PathType Container)) {
        return $null
    }
    $preferred = Join-Path $platformsDir 'android-33\android.jar'
    if (Test-Path -LiteralPath $preferred -PathType Leaf) {
        return $preferred
    }
    $candidates = Get-ChildItem -LiteralPath $platformsDir -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending |
        ForEach-Object { Join-Path $_.FullName 'android.jar' } |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf }
    if ($candidates) {
        return @($candidates)[0]
    }
    return $null
}

function Resolve-Aapt2 {
    $sdk = $env:ANDROID_HOME
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        $sdk = $env:ANDROID_SDK_ROOT
    }
    if ([string]::IsNullOrWhiteSpace($sdk)) {
        return $null
    }
    $buildToolsRoot = Join-Path $sdk 'build-tools'
    if (-not (Test-Path -LiteralPath $buildToolsRoot -PathType Container)) {
        return $null
    }
    $versionDirs = @(Get-ChildItem -LiteralPath $buildToolsRoot -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending)
    $ordered = New-Object System.Collections.Generic.List[object]
    foreach ($dir in @($versionDirs | Where-Object { $_.Name -eq '34.0.0' })) { $ordered.Add($dir) }
    foreach ($dir in $versionDirs) {
        if ($dir.Name -ne '34.0.0') { $ordered.Add($dir) }
    }
    foreach ($dir in $ordered) {
        $candidate = Join-Path $dir.FullName 'aapt2.exe'
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return $candidate
        }
    }
    return $null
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

function Get-NativeFirstLine {
    param(
        [string]$FilePath,
        [string[]]$Arguments
    )
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $line = & $FilePath @Arguments 2>&1 | Select-Object -First 1
        return [string]$line
    }
    finally {
        $ErrorActionPreference = $previous
    }
}

$javaCommand = Get-Command 'java.exe' -ErrorAction SilentlyContinue
$javacCommand = Get-Command 'javac.exe' -ErrorAction SilentlyContinue
if (-not $javaCommand) { throw 'java.exe was not found on PATH.' }
if (-not $javacCommand) { throw 'javac.exe was not found on PATH.' }
$javaExe = $javaCommand.Source
$javacExe = $javacCommand.Source

$androidJar = Resolve-AndroidJar
$aapt2 = Resolve-Aapt2
if (-not $androidJar) {
    throw 'android.jar is required: the F2 service and Binder sources import Android classes. Set ANDROID_HOME.'
}
if (-not $aapt2) {
    throw 'aapt2.exe was not found under the Android SDK build-tools directory.'
}

Write-Output '=== Aluro Fan test runner ==='
Write-Output ("Repository  : {0}" -f $RepoRoot)
Write-Output ("Java        : {0}" -f (Get-NativeFirstLine -FilePath $javaExe -Arguments @('-version')))
Write-Output ("javac       : {0}" -f $javacExe)
Write-Output ("android.jar : {0}" -f $androidJar)
Write-Output ("aapt2       : {0}" -f $aapt2)

$appSources = @()
if (Test-Path -LiteralPath $appSourceDir -PathType Container) {
    $appSources = @(Get-ChildItem -LiteralPath $appSourceDir -Recurse -File -Filter '*.java' | Sort-Object FullName)
}
if ($appSources.Count -eq 0) {
    throw "No Java sources found under $appSourceDir"
}

$testSources = @()
if (Test-Path -LiteralPath $testsDir -PathType Container) {
    $testSources = @(Get-ChildItem -LiteralPath $testsDir -Recurse -File -Filter '*.java' | Sort-Object FullName)
}
if ($testSources.Count -eq 0) {
    throw "No Java test sources found under $testsDir"
}

Write-Output ("Sources     : {0} app, {1} test" -f $appSources.Count, $testSources.Count)

# Android application sources reference the generated R class. Generate it
# from the real manifest/resources on every run so the JVM compile always uses
# the resource ids that actually exist.
$manifestPath = Join-Path $RepoRoot 'app\AndroidManifest.xml'
$resDir = Join-Path $RepoRoot 'app\res'
$resolvedBuildDir = [System.IO.Path]::GetFullPath($buildDir)
$repoPrefix = [System.IO.Path]::GetFullPath($RepoRoot).TrimEnd('\') + '\'
if (-not $resolvedBuildDir.StartsWith($repoPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "Refusing to use a build directory outside the repository: $resolvedBuildDir"
}
if (-not (Test-Path -LiteralPath $buildDir -PathType Container)) {
    New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
}
$testGenDir = Join-Path $buildDir 'test-gen'
$testResourcesZip = Join-Path $buildDir 'test-resources.zip'
$testResourcesApk = Join-Path $buildDir 'test-resources.apk'
foreach ($generated in @($testGenDir, $testResourcesZip, $testResourcesApk)) {
    if (Test-Path -LiteralPath $generated) {
        Remove-Item -LiteralPath $generated -Recurse -Force
    }
}
New-Item -ItemType Directory -Force -Path $testGenDir | Out-Null

Write-Output 'Generating R.java...'
$compileResourcesExit = Invoke-Native -FilePath $aapt2 -Arguments @(
    'compile', '--dir', $resDir, '-o', $testResourcesZip
)
if ($compileResourcesExit -ne 0) {
    Write-Output ("RESULT: FAIL (aapt2 compile exited with code {0})" -f $compileResourcesExit)
    exit 1
}
$linkResourcesExit = Invoke-Native -FilePath $aapt2 -Arguments @(
    'link',
    '-o', $testResourcesApk,
    '-I', $androidJar,
    '--manifest', $manifestPath,
    '--java', $testGenDir,
    '--min-sdk-version', '29',
    '--target-sdk-version', '29',
    '--auto-add-overlay',
    $testResourcesZip
)
if ($linkResourcesExit -ne 0) {
    Write-Output ("RESULT: FAIL (aapt2 link exited with code {0})" -f $linkResourcesExit)
    exit 1
}
$generatedSources = @(Get-ChildItem -LiteralPath $testGenDir -Recurse -File -Filter '*.java' |
    Sort-Object FullName)
if ($generatedSources.Count -eq 0) {
    throw "aapt2 did not generate any R.java sources under $testGenDir"
}

# Discover test classes from all test sources and validate their entry point.
$testClasses = New-Object System.Collections.Generic.List[object]
foreach ($testSource in $testSources) {
    $text = [System.IO.File]::ReadAllText($testSource.FullName, [System.Text.Encoding]::UTF8)
    $hasMain = $text -match 'public\s+static\s+void\s+main\s*\(\s*String\s*(\[\s*\]|\.\.\.)'
    if (-not $hasMain) {
        continue
    }
    $relative = $testSource.FullName.Substring($testsDir.Length).TrimStart('\', '/')
    $className = $relative.Substring(0, $relative.Length - 5).Replace('\', '.').Replace('/', '.')
    $testClasses.Add([pscustomobject]@{
        Name = $className
        Path = $testSource.FullName
    })
}

if ($testClasses.Count -eq 0) {
    throw "No test classes with public static void main(String[]) were found under $testsDir"
}

# Always compile from scratch so stale classes can never produce a green run.
if (Test-Path -LiteralPath $testClassesDir) {
    $resolved = (Resolve-Path -LiteralPath $testClassesDir).Path
    $expected = [System.IO.Path]::GetFullPath($testClassesDir)
    if ($resolved -ne $expected) {
        throw "Refusing to remove unexpected path: $resolved"
    }
    Remove-Item -LiteralPath $testClassesDir -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $testClassesDir | Out-Null

$compileArguments = @(
    '--release', '8',
    '-parameters',
    '-encoding', 'UTF-8',
    '-Xlint:-options',
    '-d', $testClassesDir,
    '-classpath', $androidJar
)
$compileArguments += @($appSources.FullName)
$compileArguments += @($generatedSources.FullName)
$compileArguments += @($testSources.FullName)

Write-Output 'Compiling...'
$compileExit = Invoke-Native -FilePath $javacExe -Arguments $compileArguments
if ($compileExit -ne 0) {
    Write-Output ''
    Write-Output ("RESULT: FAIL (javac exited with code {0})" -f $compileExit)
    exit 1
}

$classPath = $testClassesDir
if ($androidJar) {
    $classPath = $testClassesDir + [System.IO.Path]::PathSeparator + $androidJar
}

Write-Output ("Running {0} test class(es)..." -f $testClasses.Count)
Write-Output ''

$passed = 0
$failed = 0
$total = 0
foreach ($testClass in $testClasses) {
    $total++
    $classFile = Join-Path $testClassesDir (($testClass.Name -replace '\.', '\') + '.class')
    if (-not (Test-Path -LiteralPath $classFile -PathType Leaf)) {
        Write-Output ("[FAIL] {0} (compiled class not found)" -f $testClass.Name)
        $failed++
        continue
    }

    $javaArguments = @(
        ("-Dfanctl.repoRoot={0}" -f $RepoRoot),
        '-Dfile.encoding=UTF-8',
        '-cp', $classPath,
        $testClass.Name
    )

    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @(& $javaExe @javaArguments 2>&1 | ForEach-Object { $_.ToString() })
        $testExit = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    $timer.Stop()
    $elapsed = [int]$timer.ElapsedMilliseconds

    if ($testExit -eq 0) {
        Write-Output ("[PASS] {0} ({1} ms)" -f $testClass.Name, $elapsed)
        $passed++
    } else {
        Write-Output ("[FAIL] {0} (exit {1}, {2} ms)" -f $testClass.Name, $testExit, $elapsed)
        foreach ($line in $output) {
            Write-Output ("    " + $line)
        }
        $failed++
    }
}

Write-Output ''
Write-Output ('-' * 52)
if ($failed -eq 0) {
    Write-Output ("RESULT: PASS ({0}/{0} tests, 0 failed)" -f $total)
    exit 0
}

Write-Output ("RESULT: FAIL ({0}/{1} passed, {2} failed)" -f $passed, $total, $failed)
exit 1
