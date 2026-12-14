# Deploys to staging: k3s on the nextrole Azure VM (Austria East, B2als_v2, 4 GB), https://thenextrole.tech.
# Builds the images on this PC (as deploy-local.ps1), sends them over SSH (no registry), imports them
# into k3s, then runs Helm through an SSH tunnel to the k3s API (127.0.0.1:16443 here).
# Only touches the k3s namespace nextrole.
# Usage: ./scripts/deploy-staging.ps1                      (every service)
#        ./scripts/deploy-staging.ps1 -Services career,web
#        ./scripts/deploy-staging.ps1 -Services web -SkipBuild -Tag dev-20261124151533
param([string[]]$Services = @('account', 'gateway', 'ai', 'coach', 'career', 'web'), [string]$Tag, [switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$server = 'yassine@74.148.59.114'
$key = Join-Path $HOME '.ssh\nextrole_azure'
$context = 'nextrole-staging'
$env:KUBECONFIG = Join-Path $HOME '.kube\nextrole-staging.yaml'
$helm = Join-Path $root '.tools\bin\helm.exe'
if (-not (Test-Path $helm)) { $helm = (Get-Command helm -ErrorAction Stop).Source }
$Services = @($Services | ForEach-Object { $_ -split ',' } | Where-Object { $_ })

if (-not $Tag) {
  $ErrorActionPreference = 'Continue'
  $sha = git -C $root rev-parse --short HEAD 2>$null
  $dirty = git -C $root status --porcelain 2>$null
  $ErrorActionPreference = 'Stop'
  $Tag = if ($sha -and -not $dirty) { "$sha" } else { 'dev-' + (Get-Date -Format 'yyyyMMddHHmmss') }
}

# 1. Images, built like deploy-local.ps1
if (-not $SkipBuild) {
  $java = @($Services | Where-Object { $_ -ne 'web' })
  if ($java) {
    Write-Host "== Images nextrole.local/{$($java -join ',')}:$Tag"
    & (Join-Path $root 'scripts\mvn.ps1') -pl (($java | ForEach-Object { "services/$_" }) -join ',') -am -DskipTests package jib:dockerBuild "-Dimage.tag=$Tag"
    if ($LASTEXITCODE -ne 0) { throw "Image build failed (exit $LASTEXITCODE)" }
  }
  if ($Services -contains 'web') {
    Write-Host "== Image nextrole.local/web:$Tag"
    Push-Location (Join-Path $root 'web')
    try {
      $ErrorActionPreference = 'Continue'
      npm run build -- --configuration production 2>&1 | Select-String -Pattern 'ERROR|error TS|Application bundle' | ForEach-Object { $_.Line }
      if ($LASTEXITCODE -ne 0) { throw "web build failed (exit $LASTEXITCODE)" }
      docker build -q -t "nextrole.local/web:$Tag" . | Out-Null
      if ($LASTEXITCODE -ne 0) { throw "web image failed (exit $LASTEXITCODE)" }
      $ErrorActionPreference = 'Stop'
    } finally { Pop-Location }
  }
}

# 2. Send and import
$images = @($Services | ForEach-Object { "nextrole.local/${_}:$Tag" })
# The whisper sidecar of ai (deploy/whisper): sent once, when the server does not have it yet
$whisper = ((Get-Content (Join-Path $root 'deploy\helm\values\ai.yaml')) -match '^\s*image:\s*nextrole\.local/whisper:' | Select-Object -First 1) -replace '^\s*image:\s*', ''
if (-not $whisper) { throw 'whisper image not found in deploy/helm/values/ai.yaml' }
if ($Services -contains 'ai') {
  $has = ssh -i $key -o BatchMode=yes $server "sudo k3s ctr -n k8s.io images ls -q name==$whisper"
  if (-not ($has -match 'whisper')) { $images += $whisper }
}
$tar = Join-Path ([IO.Path]::GetTempPath()) "nextrole-$Tag.tar"
Write-Host "== Send $($images.Count) image(s)"
docker save -o $tar @images
if ($LASTEXITCODE -ne 0) { throw 'docker save failed' }
try {
  scp -q -C -i $key -o BatchMode=yes $tar "${server}:/tmp/nextrole-images.tar"
  if ($LASTEXITCODE -ne 0) { throw 'scp failed' }
  ssh -i $key -o BatchMode=yes $server 'sudo k3s ctr -n k8s.io images import /tmp/nextrole-images.tar >/dev/null && rm -f /tmp/nextrole-images.tar'
  if ($LASTEXITCODE -ne 0) { throw 'image import failed' }
} finally { Remove-Item $tar -ErrorAction SilentlyContinue }

# 3. Helm through a tunnel (opened here unless one is already up)
$tunnel = $null
if (-not (Test-NetConnection 127.0.0.1 -Port 16443 -InformationLevel Quiet -WarningAction SilentlyContinue)) {
  $tunnel = Start-Process ssh -ArgumentList @('-i', "`"$key`"", '-o', 'BatchMode=yes', '-o', 'ExitOnForwardFailure=yes', '-N', '-L', '16443:127.0.0.1:6443', $server) -WindowStyle Hidden -PassThru
  # The tunnel can take more than a few seconds (2026-12-07: Helm found it closed after 4 s).
  for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 2
    if (Test-NetConnection 127.0.0.1 -Port 16443 -InformationLevel Quiet -WarningAction SilentlyContinue) { break }
  }
}
try {
  $chart = Join-Path $root 'deploy\helm\service'
  foreach ($service in $Services) {
    Write-Host "== Helm: $service"
    $ErrorActionPreference = 'Continue'
    & $helm --kube-context $context upgrade --install $service $chart --namespace nextrole `
      -f (Join-Path $root "deploy\helm\values\$service.yaml") -f (Join-Path $root "deploy\helm\values\staging\$service.yaml") `
      --set "image.tag=$Tag" --wait --timeout 8m
    if ($LASTEXITCODE -ne 0) { throw "Deploy of $service failed (exit $LASTEXITCODE)" }
    $ErrorActionPreference = 'Stop'
  }
  # Old images of these services: keep the running one only
  ssh -i $key -o BatchMode=yes $server "sudo k3s crictl rmi --prune >/dev/null 2>&1; true"
} finally { if ($tunnel) { Stop-Process -Id $tunnel.Id -ErrorAction SilentlyContinue } }
Write-Host "Deployed $Tag to https://thenextrole.tech"
