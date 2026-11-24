# Builds the images straight into Docker Desktop's engine, then deploys them with Helm (namespace
# nextrole, context docker-desktop). Jenkins does the same on main; this is for a quick local try.
#   Java services: Jib (mvn jib:dockerBuild), no Dockerfile.
#   web: npm run build on this PC (Node 22.22+), then docker build web/.
# Usage: ./scripts/deploy-local.ps1                       (every service)
#        ./scripts/deploy-local.ps1 -Services gateway,web
param([string[]]$Services = @('account', 'gateway', 'ai', 'coach', 'career', 'web'), [string]$Tag)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$context = 'docker-desktop'
$helm = Join-Path $root '.tools\bin\helm.exe'
if (-not (Test-Path $helm)) { $helm = (Get-Command helm -ErrorAction Stop).Source }
$Services = @($Services | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$known = Get-ChildItem (Join-Path $root 'services') -Directory | ForEach-Object Name
$java = @($Services | Where-Object { $_ -ne 'web' -and $known -contains $_ })
$missing = @($Services | Where-Object { $_ -ne 'web' -and $known -notcontains $_ })
if ($missing) { Write-Host "Skipped (not written yet): $($missing -join ', ')" }

if (-not $Tag) {
  $ErrorActionPreference = 'Continue'
  $sha = git -C $root rev-parse --short HEAD 2>$null
  $dirty = git -C $root status --porcelain 2>$null
  $ErrorActionPreference = 'Stop'
  $Tag = if ($sha -and -not $dirty) { "$sha" } else { 'dev-' + (Get-Date -Format 'yyyyMMddHHmmss') }
}

if ($java) {
  Write-Host "== Images nextrole.local/{$($java -join ',')}:$Tag"
  $modules = ($java | ForEach-Object { "services/$_" }) -join ','
  & (Join-Path $root 'scripts\mvn.ps1') -pl $modules -am -DskipTests package jib:dockerBuild "-Dimage.tag=$Tag"
  if ($LASTEXITCODE -ne 0) { throw "Image build failed (exit $LASTEXITCODE)" }
}
if ($Services -contains 'web') {
  Write-Host "== Image nextrole.local/web:$Tag"
  Push-Location (Join-Path $root 'web')
  try {
    $ErrorActionPreference = 'Continue'
    npm run build -- --configuration production 2>&1 | Select-String -Pattern 'ERROR|error TS|Output location|Application bundle' | ForEach-Object { $_.Line }
    if ($LASTEXITCODE -ne 0) { throw "web build failed (exit $LASTEXITCODE)" }
    docker build -q -t "nextrole.local/web:$Tag" . | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "web image failed (exit $LASTEXITCODE)" }
    $ErrorActionPreference = 'Stop'
  } finally { Pop-Location }
}

$chart = Join-Path $root 'deploy\helm\service'
foreach ($service in @($java + @($Services | Where-Object { $_ -eq 'web' }))) {
  Write-Host "== Helm: $service"
  $ErrorActionPreference = 'Continue'
  & $helm --kube-context $context upgrade --install $service $chart --namespace nextrole `
    -f (Join-Path $root "deploy\helm\values\$service.yaml") -f (Join-Path $root "deploy\helm\values\local\$service.yaml") `
    --set "image.tag=$Tag" --wait --timeout 5m
  if ($LASTEXITCODE -ne 0) { throw "Deploy of $service failed (exit $LASTEXITCODE)" }
  $ErrorActionPreference = 'Stop'
}
Write-Host "Deployed $Tag."
