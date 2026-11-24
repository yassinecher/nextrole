# Installs or updates Jenkins in the local cluster (namespace ci), safe to run again:
# the build agent image, the admin Secret from .env, the deployer account and Maven cache, then the chart.
# UI: http://jenkins.localhost:3400, user admin, password JENKINS_ADMIN_PASSWORD in .env.
# Usage: ./scripts/jenkins-up.ps1   (after ./scripts/cluster-up.ps1)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$context = 'docker-desktop'
$helm = Join-Path $root '.tools\bin\helm.exe'
if (-not (Test-Path $helm)) { $helm = (Get-Command helm -ErrorAction Stop).Source }
$jenkins = Join-Path $root 'deploy\jenkins'

function Invoke-Checked([string]$what, [scriptblock]$command) {
  Write-Host "== $what"
  $ErrorActionPreference = 'Continue'
  & $command
  if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

# A Windows path as Docker Desktop's VM sees it: C:\Users\x -> /run/desktop/mnt/host/c/Users/x
function ConvertTo-VmPath([string]$path) {
  $full = [IO.Path]::GetFullPath($path)
  '/run/desktop/mnt/host/' + $full.Substring(0, 1).ToLower() + ($full.Substring(2) -replace '\\', '/')
}

$repoGit = ConvertTo-VmPath (Join-Path $root '.git')
$hostM2 = ConvertTo-VmPath (Join-Path $env:USERPROFILE '.m2\repository')
if (-not (Test-Path (Join-Path $env:USERPROFILE '.m2\repository'))) {
  New-Item -ItemType Directory -Force (Join-Path $env:USERPROFILE '.m2\repository') | Out-Null
}

Invoke-Checked 'Agent image' { docker build -q -t nextrole.local/jenkins-agent:1 (Join-Path $jenkins 'agent') }
Invoke-Checked 'Admin Secret from .env' { node (Join-Path $root 'scripts\k8s-secrets.mjs') ci }
Invoke-Checked 'Deployer account and Maven cache' { kubectl --context $context apply -f (Join-Path $jenkins 'build.yaml') }

$values = Join-Path ([IO.Path]::GetTempPath()) 'nextrole-jenkins-values.yaml'
$text = (Get-Content (Join-Path $jenkins 'values.yaml') -Raw).Replace('__REPO_GIT__', $repoGit).Replace('__HOST_M2__', $hostM2)
[IO.File]::WriteAllText($values, $text, (New-Object Text.UTF8Encoding $false))
try {
  Invoke-Checked 'Jenkins' {
    & $helm --kube-context $context upgrade --install jenkins jenkins/jenkins --version 5.13.3 `
      --namespace ci -f $values --wait --timeout 10m
  }
} finally {
  Remove-Item $values -ErrorAction SilentlyContinue
}
Write-Host 'Jenkins ready: http://jenkins.localhost:3400'
