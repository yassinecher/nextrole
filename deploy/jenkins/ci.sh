#!/usr/bin/env bash
# The steps of the Jenkinsfile, kept here so they also run by hand in the build pod
# (image nextrole.local/jenkins-agent: JDK 21, Maven, Helm, git and the Docker socket).
#   ci.sh changed [<commit>]   services to build since <commit>; all of them when unsure
#   ci.sh build <service>...   tests, then images with Jib, loaded into Docker (pods use pullPolicy Never)
#   ci.sh deploy <service>...  helm upgrade --install in namespace nextrole, waits until ready
# The image tag is $TAG, or else the commit's short hash.
set -euo pipefail
cd "$(dirname "$0")/../.."

ALL=(account gateway ai coach career)
BASE_IMAGE=eclipse-temurin:21-jre-alpine

image_tag() { echo "${TAG:-$(git rev-parse --short=7 HEAD)}"; }

check_services() {
  [[ $# -gt 0 ]] || { echo "no service given" >&2; exit 2; }
  for s in "$@"; do
    [[ " ${ALL[*]} " == *" $s "* ]] || { echo "unknown service: $s" >&2; exit 2; }
  done
}

changed() {
  local since="${1:-}" files
  if [[ -z "$since" ]] || ! git cat-file -e "${since}^{commit}" 2>/dev/null; then
    echo "${ALL[*]}"
    return
  fi
  files="$(git diff --name-only "$since" HEAD)"
  # Shared code, build or deployment files: every service
  if grep -qE '^(pom\.xml|libs/|deploy/helm/service/|deploy/jenkins/|Jenkinsfile)' <<<"$files"; then
    echo "${ALL[*]}"
    return
  fi
  local out=()
  for s in "${ALL[@]}"; do
    if grep -qE "^(services/$s/|deploy/helm/values/(local/)?$s\.yaml$)" <<<"$files"; then out+=("$s"); fi
  done
  echo "${out[*]}"
}

build() {
  check_services "$@"
  local tag modules
  tag="$(image_tag)"
  modules="$(printf 'services/%s,' "$@")"
  mkdir -p target
  java deploy/jenkins/LoadImage.java save "$BASE_IMAGE" target/base-image.tar
  mvn -pl "${modules%,}" -am verify jib:buildTar \
    "-Djib.base=tar://$PWD/target/base-image.tar" "-Dimage.tag=$tag"
  for s in "$@"; do
    java deploy/jenkins/LoadImage.java load "services/$s/target/jib-image.tar"
  done
}

deploy() {
  check_services "$@"
  local tag
  tag="$(image_tag)"
  for s in "$@"; do
    helm upgrade --install "$s" deploy/helm/service --namespace nextrole \
      -f "deploy/helm/values/$s.yaml" -f "deploy/helm/values/local/$s.yaml" \
      --set "image.tag=$tag" --wait --timeout 5m
  done
}

case "${1:-}" in
  changed) changed "${2:-}" ;;
  build) shift; build "$@" ;;
  deploy) shift; deploy "$@" ;;
  *) echo "usage: ci.sh changed [<commit>] | build <service>... | deploy <service>..." >&2; exit 2 ;;
esac
