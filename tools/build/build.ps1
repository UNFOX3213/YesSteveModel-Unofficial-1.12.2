<#
.SYNOPSIS
    Rebuilds the distributable jar without Gradle.

.DESCRIPTION
    The committed Gradle setup cannot run any more: the pinned RetroFuturaGradle 1.3.35 has been
    removed from the GTNH repository, and the versions that remain are built for Java 25
    (class major 69), which Gradle 8.7 cannot process.

    This script does a targeted rebuild instead. It takes an already-published jar as the base,
    recompiles the classes listed in classes.txt that live entirely in this repository, remaps
    their Minecraft references from MCP to SRG names, and writes the result back into a copy of
    that jar.

    Why the remap matters: the base jar is already remapped, so a recompiled class that still
    refers to a Minecraft method by its MCP name fails at runtime with NoSuchMethodError. That is
    not hypothetical - the first build of the shader fix called Minecraft.isGamePaused() and
    crashed. The script refuses to finish while such names remain.

.PARAMETER JdkHome
    JDK 17 installation (javac, jar, java). Defaults to $env:JAVA17_HOME.

.PARAMETER LibsDir
    A Minecraft "libraries" directory holding the 1.12.2 versions of guava, commons-lang3, jsr305,
    fastutil, gson, commons-io and log4j-api. Defaults to $env:MINECRAFT_LIBRARIES.

.PARAMETER BaseJar
    Jar to start from. Defaults to dist/Yes-Steve-Model-Unofficial-1.0.1-v3.jar.

.PARAMETER Out
    Where the rebuilt jar is written. Defaults to build/Yes-Steve-Model-Unofficial-1.0.1-v3.jar.

.PARAMETER KeepWork
    Keep the intermediate build directory for inspection.

.EXAMPLE
    ./build.ps1 -JdkHome 'C:\jdk-17' -LibsDir 'C:\Users\me\.minecraft\libraries'
#>
[CmdletBinding()]
param(
    [string]$JdkHome = $env:JAVA17_HOME,
    [string]$LibsDir = $env:MINECRAFT_LIBRARIES,
    [string]$BaseJar,
    [string]$Out,
    [switch]$KeepWork
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

$here     = $PSScriptRoot
$repoRoot = Split-Path -Parent (Split-Path -Parent $here)
$srcRoot  = Join-Path $repoRoot 'src\main\java'
$tmpRoot  = Join-Path $repoRoot 'build\tools'

if (-not $BaseJar) { $BaseJar = Join-Path $repoRoot 'dist\Yes-Steve-Model-Unofficial-1.0.1-v3.jar' }
if (-not $Out)     { $Out     = Join-Path $repoRoot 'build\Yes-Steve-Model-Unofficial-1.0.1-v3.jar' }

function Fail([string]$message) {
    Write-Host "ERROR: $message" -ForegroundColor Red
    exit 1
}

function Read-List([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return @() }
    return @(Get-Content -LiteralPath $path |
        ForEach-Object { $_.Trim() } |
        Where-Object { $_ -and -not $_.StartsWith('#') })
}

# Runs an external program and returns its exit code plus output. Needed because javac and java
# write progress notes to stderr, and with $ErrorActionPreference = 'Stop' PowerShell would treat
# those as terminating errors and abort the build.
function Invoke-External {
    param([string]$Exe, [string[]]$Arguments)
    $saved = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $Exe @Arguments 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $saved
    }
    return @{ Code = $code; Output = @($output) }
}

# ------------------------------------------------------------------- toolchain

Write-Host '== resolving toolchain =='
if (-not $JdkHome -or -not (Test-Path -LiteralPath (Join-Path $JdkHome 'bin\javac.exe'))) {
    $candidates = @(
        $env:JAVA17_HOME,
        $env:JAVA_HOME,
        (Join-Path ${env:ProgramFiles} 'Java\jdk-17'),
        (Join-Path ${env:ProgramFiles} 'Eclipse Adoptium\jdk-17.0.2+8'),
        (Join-Path ${env:ProgramFiles} 'Microsoft\jdk-17.0.0.0-hotspot')
    ) | Where-Object { $_ }
    $JdkHome = $null
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath (Join-Path $candidate 'bin\javac.exe')) { $JdkHome = $candidate; break }
    }
}
if (-not $JdkHome) { Fail 'JDK 17 not found. Pass -JdkHome <path> or set JAVA17_HOME.' }
$javac   = Join-Path $JdkHome 'bin\javac.exe'
$jarExe  = Join-Path $JdkHome 'bin\jar.exe'
$javaExe = Join-Path $JdkHome 'bin\java.exe'
Write-Host "   jdk     : $JdkHome"

# Every jar the recompiled classes are allowed to need. These are the Minecraft 1.12.2 library
# versions, so they normally sit next to the game instead of being downloaded by this script.
$libraryList = @(
    'com\google\guava\guava\21.0\guava-21.0.jar',
    'org\apache\commons\commons-lang3\3.5\commons-lang3-3.5.jar',
    'com\google\code\findbugs\jsr305\3.0.2\jsr305-3.0.2.jar',
    'it\unimi\dsi\fastutil\7.1.0\fastutil-7.1.0.jar',
    'com\google\code\gson\gson\2.8.0\gson-2.8.0.jar',
    'commons-io\commons-io\2.5\commons-io-2.5.jar',
    'org\apache\logging\log4j\log4j-api\2.8.1\log4j-api-2.8.1.jar'
)

function Resolve-Libraries([string]$root) {
    $found = @()
    foreach ($relative in $libraryList) {
        $candidate = Join-Path $root $relative
        if (Test-Path -LiteralPath $candidate) { $found += $candidate }
    }
    if ($found.Count -eq $libraryList.Count) { return $found }
    return $null
}

$libRoots = @($LibsDir, $env:MINECRAFT_LIBRARIES, (Join-Path $env:APPDATA '.minecraft\libraries')) |
    Where-Object { $_ } | Select-Object -Unique
$libs = $null
foreach ($root in $libRoots) {
    if (Test-Path -LiteralPath $root) {
        $libs = Resolve-Libraries $root
        if ($libs) { Write-Host "   libs    : $root"; break }
    }
}
if (-not $libs) {
    Fail "Could not resolve every library under -LibsDir. Expected all of:`n  $($libraryList -join "`n  ")"
}

if (-not (Test-Path -LiteralPath $BaseJar)) { Fail "base jar not found: $BaseJar" }
Write-Host "   base    : $BaseJar"

$workDir    = Join-Path $tmpRoot 'work'
$classesDir = Join-Path $tmpRoot 'classes'
$toolDir    = Join-Path $tmpRoot 'remap'
if (Test-Path -LiteralPath $tmpRoot) { Remove-Item -LiteralPath $tmpRoot -Recurse -Force }
New-Item -ItemType Directory -Force -Path $workDir, $classesDir, $toolDir | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Out) | Out-Null

# ------------------------------------------------------------------- unpack base

Write-Host '== unpacking base jar =='
Push-Location $workDir
$unpack = Invoke-External $jarExe @('xf', $BaseJar)
Pop-Location
if ($unpack.Code -ne 0) {
    $unpack.Output | ForEach-Object { Write-Host "   $_" }
    Fail 'failed to unpack the base jar'
}
if (-not (Test-Path -LiteralPath (Join-Path $workDir 'META-INF\MANIFEST.MF'))) {
    Fail 'the base jar has no META-INF/MANIFEST.MF'
}

# ------------------------------------------------------------------- sources

Write-Host '== collecting sources =='
$sources = New-Object System.Collections.Generic.List[string]
foreach ($entry in Read-List (Join-Path $here 'classes.txt')) {
    if ($entry.StartsWith('dir:')) {
        $dir = Join-Path $srcRoot ($entry.Substring(4) -replace '/', '\')
        if (-not (Test-Path -LiteralPath $dir)) { Fail "classes.txt lists a missing directory: $dir" }
        Get-ChildItem -LiteralPath $dir -Recurse -Filter *.java | ForEach-Object { $sources.Add($_.FullName) }
        continue
    }
    if ($entry.Contains('=')) {
        $parts = $entry.Split('=', 2)
        $copy = Join-Path $here ($parts[1] -replace '/', '\')
        if (-not (Test-Path -LiteralPath $copy)) { Fail "down-levelled copy missing: $copy" }
        $sources.Add($copy)
        continue
    }
    $file = Join-Path $srcRoot ($entry -replace '/', '\')
    if (-not (Test-Path -LiteralPath $file)) { Fail "classes.txt lists a missing file: $file" }
    $sources.Add($file)
}
Get-ChildItem -LiteralPath (Join-Path $here 'stubs') -Recurse -Filter *.java |
    ForEach-Object { $sources.Add($_.FullName) }
if ($sources.Count -eq 0) { Fail 'no sources to compile' }
Write-Host "   $($sources.Count) source file(s)"

$stampFile = Join-Path $here 'downlevel\SOURCE.sha256'
$tracked   = Join-Path $srcRoot 'com\fox\ysmu\client\model\CustomPlayerModel.java'
if ((Test-Path -LiteralPath $stampFile) -and (Test-Path -LiteralPath $tracked)) {
    $known = (Get-Content -LiteralPath $stampFile -Raw).Trim()
    $now   = (Get-FileHash -LiteralPath $tracked -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($known -ne $now) {
        Write-Host '   WARNING: CustomPlayerModel.java changed since downlevel/CustomPlayerModel.java' -ForegroundColor Yellow
        Write-Host '            was written. Re-apply the down-levelling and update downlevel/SOURCE.sha256.' -ForegroundColor Yellow
    }
}

# ------------------------------------------------------------------- compile

Write-Host '== compiling =='
$classpath = (@($workDir) + $libs) -join ';'
$javacArgs = @('-J-Dfile.encoding=UTF-8', '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-proc:none',
    '-cp', $classpath, '-d', $classesDir) + $sources.ToArray()
$compile = Invoke-External $javac $javacArgs
$compile.Output |
    Where-Object { "$_" -notmatch 'unchecked or unsafe operations|Recompile with -Xlint|Recompile with -Xlint' } |
    ForEach-Object { Write-Host "   $_" }
if ($compile.Code -ne 0) { Fail 'compilation failed' }

# ------------------------------------------------------------------- remap

Write-Host '== remapping Minecraft references =='
$toolBuild = Invoke-External $javac @('-J-Dfile.encoding=UTF-8', '-nowarn', '-d', $toolDir, (Join-Path $here 'RemapTool.java'))
if ($toolBuild.Code -ne 0) {
    $toolBuild.Output | ForEach-Object { Write-Host "   $_" }
    Fail 'could not build RemapTool'
}

$mapPairs = Read-List (Join-Path $here 'srg-map.txt')
if ($mapPairs.Count -eq 0) { Fail 'srg-map.txt is empty' }

function Invoke-McpCheck {
    # -Dfile.encoding=UTF-8 matters: the repository path can contain non-ASCII characters and
    # JDK 17 would otherwise print them in the system encoding, which the console then mis-decodes.
    $result = Invoke-External $javaExe @('-Dfile.encoding=UTF-8', '-cp', $toolDir, 'RemapTool', 'check', $classesDir)
    return @($result.Output | ForEach-Object { "$_" } | Where-Object { $_ -like 'MCP NAME*' })
}

$flagged = Invoke-McpCheck
if ($flagged.Count -gt 0) {
    $files = $flagged | ForEach-Object { ($_ -split "`t")[1] } | Select-Object -Unique
    foreach ($file in $files) {
        $relative = $file
        if ($relative.StartsWith($classesDir)) { $relative = $relative.Substring($classesDir.Length).TrimStart('\') }
        Write-Host "   remapping $relative"
        $remapped = Invoke-External $javaExe (@('-Dfile.encoding=UTF-8', '-cp', $toolDir, 'RemapTool', 'remap', $file) + $mapPairs)
        if ($remapped.Code -ne 0) {
            $remapped.Output | ForEach-Object { Write-Host "   $_" }
            Fail "remap failed for $relative"
        }
    }
    $flagged = Invoke-McpCheck
}
if ($flagged.Count -gt 0) {
    $flagged | ForEach-Object { Write-Host "   $_" }
    Fail 'MCP-named Minecraft references remain; add them to srg-map.txt'
}
Write-Host '   all Minecraft references are SRG-shaped'

# ------------------------------------------------------------------- write back

Write-Host '== writing into the jar =='
$copied = 0
Get-ChildItem -LiteralPath $classesDir -Recurse -Filter *.class | ForEach-Object {
    $relative = $_.FullName.Substring($classesDir.Length + 1)
    if ($relative -like 'net\minecraft\*') { return }   # stubs are compile-only
    if ($relative -like 'net\minecraftforge\*') { return }   # Forge stubs are compile-only too
    if ($relative -like 'org\jetbrains\*') { return }   # stub annotations, compile-only
    $destination = Join-Path $workDir $relative
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $destination) | Out-Null
    Copy-Item -LiteralPath $_.FullName -Destination $destination -Force
    $copied++
}
Write-Host "   $copied class file(s) overlaid"

foreach ($entry in Read-List (Join-Path $here 'remove.txt')) {
    $target = Join-Path $workDir ($entry -replace '/', '\')
    if (Test-Path -LiteralPath $target) {
        Remove-Item -LiteralPath $target -Force
        Write-Host "   removed $entry"
    }
}

if (Test-Path -LiteralPath (Join-Path $workDir 'net\minecraft')) { Fail 'stub classes leaked into the jar' }
if (Test-Path -LiteralPath (Join-Path $workDir 'net\minecraftforge')) { Fail 'Forge stub classes leaked into the jar' }
if (Test-Path -LiteralPath (Join-Path $workDir 'org\jetbrains')) { Fail 'stub classes leaked into the jar' }

# ------------------------------------------------------------------- checks

Write-Host '== checking class versions =='
$above = 0
$total = 0
Get-ChildItem -LiteralPath $workDir -Recurse -Filter *.class | ForEach-Object {
    $total++
    $stream = [System.IO.File]::OpenRead($_.FullName)
    $header = New-Object byte[] 8
    [void]$stream.Read($header, 0, 8)
    $stream.Close()
    $major = ($header[6] -shl 8) -bor $header[7]
    if ($major -gt 52) {
        Write-Host "   ABOVE 52 ($major): $($_.Name)" -ForegroundColor Red
        $above++
    }
}
if ($above -gt 0) { Fail "$above class file(s) are newer than Java 8" }
Write-Host "   $total class file(s), all <= major 52"

# ------------------------------------------------------------------- package

Write-Host '== packaging =='
if (Test-Path -LiteralPath $Out) { Remove-Item -LiteralPath $Out -Force }
Push-Location $workDir
$pack = Invoke-External $jarExe @('cfm', $Out, (Join-Path $workDir 'META-INF\MANIFEST.MF'), '-C', $workDir, '.')
Pop-Location
if ($pack.Code -ne 0) {
    $pack.Output | ForEach-Object { Write-Host "   $_" }
    Fail 'packaging failed'
}

if (-not $KeepWork) { Remove-Item -LiteralPath $tmpRoot -Recurse -Force }

Write-Host ''
Write-Host "built : $Out"
Write-Host "size  : $((Get-Item -LiteralPath $Out).Length) bytes"
Write-Host "sha256: $((Get-FileHash -LiteralPath $Out -Algorithm SHA256).Hash.ToLowerInvariant())"
