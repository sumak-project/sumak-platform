#!/usr/bin/env bash
# Usage: scripts/dev/build-apk.sh [dev|qa|prod|all]   (default: all)
# Builds apps/mobile/dist-apk/sumak-<env>.apk inside Docker. See apps/mobile/README.md.
#   SUMAK_DEV_CA        public DEV certificate (default ~/.sumak/tls/dev/selfsigned.crt)
#   SUMAK_GOOGLE_SERVICES  google-services.json of the Firebase project (default docs/google-services.json);
#                       used for an environment only if it lists that build's package; never committed
#   SUMAK_QA_CA         optional public QA certificate (PEM) trusted for the QA host
#   SUMAK_QA_API_URL    optional HTTPS override for the QA sslip.io origin
#   SUMAK_PROD_API_URL  https URL of PROD
#   SUMAK_QA_FALLBACK_URL / SUMAK_PROD_FALLBACK_URL  optional https address (CNAME/ALB) tried only while the DNS name is unreachable
set -euo pipefail
target=${1:-all}
case $target in
  dev | qa | prod) environments=("$target") ;;
  all) environments=(dev qa prod) ;;
  *) echo "usage: $0 [dev|qa|prod|all]" >&2; exit 1 ;;
esac

# JDK 17, Android SDK 34, NDK 26.1: the versions required by React Native 0.74.
image=reactnativecommunity/react-native-android:v13.2.1@sha256:3fabecd4a5a4d5e0d2de1518a86d3bfbc3bab0397b1a81734331fa92c225a1e0
root=$(cd "$(dirname "$0")/../.." && pwd)
mobile=$root/apps/mobile
cache=$root/build/mobile-apk   # ignored by Git: staging copy, Gradle and npm caches
dev_ca=${SUMAK_DEV_CA:-$HOME/.sumak/tls/dev/selfsigned.crt}
firebase_file=${SUMAK_GOOGLE_SERVICES:-$root/docs/google-services.json}

mkdir -p "$cache/work" "$cache/home" "$mobile/dist-apk"

for env in "${environments[@]}"; do
  echo "== $env"
  extra=()
  if [[ $env == dev ]]; then
    [[ -f $dev_ca ]] || { echo "DEV certificate not found: $dev_ca (set SUMAK_DEV_CA)" >&2; exit 1; }
    # Only the certificate file is mounted, never its directory.
    extra=(-v "$(realpath "$dev_ca"):/certs/dev.crt:ro" -e SUMAK_DEV_CA=/certs/dev.crt)
  fi
  if [[ $env == qa && -n ${SUMAK_QA_CA:-} ]]; then
    # Optional: trust the QA self-signed certificate (public certificate file only) for the QA host.
    extra=(-v "$(realpath "$SUMAK_QA_CA"):/certs/qa.crt:ro" -e SUMAK_QA_CA=/certs/qa.crt)
  fi
  # Push needs the Firebase file; an environment whose package is not in it is built without push.
  package=$(node -p "require('$mobile/environments').environment('$env').androidPackage")
  if [[ -f $firebase_file ]] && grep -q "\"package_name\": *\"$package\"" "$firebase_file"; then
    extra+=(-v "$(realpath "$firebase_file"):/secrets/google-services.json:ro" -e SUMAK_GOOGLE_SERVICES_FILE=/secrets/google-services.json)
    echo "   Firebase: enabled for $package"
  else
    echo "   Firebase: $package not in the file, building without push"
  fi
  rm -f "$mobile/dist-apk/sumak-$env.apk"
  # The build runs on a copy: expo prebuild rewrites package.json and generates android/.
  docker run --rm --user "$(id -u):$(id -g)" \
    -v "$mobile:/src:ro" -v "$mobile/dist-apk:/out" -v "$cache:/cache" "${extra[@]}" \
    -e HOME=/cache/home -e GRADLE_USER_HOME=/cache/gradle -e npm_config_cache=/cache/npm \
    -e APP_ENV="$env" -e SUMAK_QA_API_URL="${SUMAK_QA_API_URL:-}" -e SUMAK_PROD_API_URL="${SUMAK_PROD_API_URL:-}" \
    -e SUMAK_QA_FALLBACK_URL="${SUMAK_QA_FALLBACK_URL:-}" -e SUMAK_PROD_FALLBACK_URL="${SUMAK_PROD_FALLBACK_URL:-}" \
    -e EXPO_PUBLIC_PREVIEW="${EXPO_PUBLIC_PREVIEW:-0}" \
    -e NODE_ENV=production -e CI=1 -e EXPO_NO_TELEMETRY=1 \
    -w /cache/work "$image" bash -euo pipefail -c '
      rsync -a --delete \
        --exclude=/node_modules --exclude=/android --exclude=/ios --exclude=/dist \
        --exclude=/dist-apk --exclude=/.expo --exclude=".env*" /src/ ./
      npm ci --include=dev --no-audit --no-fund
      npx expo prebuild --platform android --clean --no-install
      cd android
      ./gradlew --no-daemon assembleRelease
      cp app/build/outputs/apk/release/app-release.apk "/out/sumak-$APP_ENV.apk"
    '
  echo "== $env: apps/mobile/dist-apk/sumak-$env.apk"
done
