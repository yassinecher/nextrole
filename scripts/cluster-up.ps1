# Prepares the local cluster (Docker Desktop's Kubernetes, context docker-desktop), safe to run again:
# namespaces, Secrets from .env, Traefik (http://localhost:3400), CloudNativePG and the Postgres cluster.
# Usage: ./scripts/cluster-up.ps1
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$context = 'docker-desktop'
$helm = Join-Path $root '.tools\bin\helm.exe'
if (-not (Test-Path $helm)) { $helm = (Get-Command helm -ErrorAction Stop).Source }
$cluster = Join-Path $root 'deploy\cluster'

function Invoke-Checked([string]$what, [scriptblock]$command) {
  Write-Host "== $what"
  $ErrorActionPreference = 'Continue'
  & $command
  if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

Invoke-Checked 'Namespaces' { kubectl --context $context apply -f (Join-Path $cluster 'namespaces.yaml') }
Invoke-Checked 'Secrets from .env' { node (Join-Path $root 'scripts\k8s-secrets.mjs') }

Invoke-Checked 'Traefik' {
  & $helm --kube-context $context upgrade --install traefik traefik/traefik --version 42.4.2 `
    --namespace traefik -f (Join-Path $cluster 'traefik-values.yaml') --wait --timeout 5m
}
Invoke-Checked 'CloudNativePG operator' {
  & $helm --kube-context $context upgrade --install cnpg cnpg/cloudnative-pg --version 0.29.2 `
    --namespace cnpg-system -f (Join-Path $cluster 'cnpg-values.yaml') --wait --timeout 5m
}
Invoke-Checked 'Postgres cluster' { kubectl --context $context apply -f (Join-Path $cluster 'postgres.yaml') }
Invoke-Checked 'Postgres ready' {
  kubectl --context $context -n data wait --for=condition=Ready cluster/pg --timeout=10m
}
Write-Host 'Cluster ready.'
