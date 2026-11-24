# Runs Maven at the repository root with JDK 21, using the JDK and Maven already on this PC when they are not on PATH.
# Usage: ./scripts/mvn.ps1 verify   |   ./scripts/mvn.ps1 -pl services/account test
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
  $jdk = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '21' } | Sort-Object Name -Descending | Select-Object -First 1
  if (-not $jdk) { throw 'JDK 21 not found: set JAVA_HOME.' }
  $env:JAVA_HOME = $jdk.FullName
}

$mvn = (Get-Command mvn -ErrorAction SilentlyContinue).Source
if (-not $mvn) {
  $mvn = Get-ChildItem 'C:\Program Files\JetBrains' -Recurse -Filter 'mvn.cmd' -ErrorAction SilentlyContinue |
    Where-Object { $_.FullName -match 'maven3\\bin' } | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $mvn) { throw 'Maven not found: install Maven 3.9+ or put mvn on PATH.' }

Push-Location $root
# Java and Maven write notes on stderr: they must not stop the script, only the exit code counts.
$ErrorActionPreference = 'Continue'
try { & $mvn -q -B @args; exit $LASTEXITCODE } finally { Pop-Location }
