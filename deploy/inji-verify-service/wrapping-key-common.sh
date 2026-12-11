#!/bin/bash
# Shared by create-wrapping-key.sh and rotate-wrapping-key.sh. Not meant to be run on its own.
#
# The wrapping key is the AES-256 key that wraps the per-request direct_post.jwt private keys stored in the DB.
# It must be base64 of exactly 32 bytes: with any other value the service fails at startup.

NS=injiverify
SECRET_NAME=inji-verify-response-encryption
SECRET_KEY=wrapping-key
DEPLOYMENT=inji-verify-service
ENV_NAME=INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY
ROLLOUT_TIMEOUT=10m

# Generates a new key into WRAPPING_KEY and checks it. Never prints the key. Exits on any failure.
function generate_wrapping_key() {
  WRAPPING_KEY=$(openssl rand -base64 32) || { echo "ERROR: openssl failed to generate the wrapping key"; exit 1; }
  if [ -z "$WRAPPING_KEY" ]; then
    echo "ERROR: the generated wrapping key is empty"
    exit 1
  fi
  local decoded_length
  decoded_length=$(printf '%s' "$WRAPPING_KEY" | openssl base64 -d -A | wc -c | tr -d ' ') || {
    echo "ERROR: the generated wrapping key is not valid base64"; exit 1;
  }
  if [ "$decoded_length" != "32" ]; then
    echo "ERROR: the generated wrapping key decodes to $decoded_length bytes, expected 32"
    exit 1
  fi
}

function deployment_exists() {
  kubectl -n "$NS" get deployment "$DEPLOYMENT" >/dev/null 2>&1
}

# Restarts the deployment and waits for it. Returns non-zero if the rollout does not finish in time.
function restart_deployment() {
  echo "Restarting $DEPLOYMENT so the pods read the key"
  # Called inside "if !", where set -e is off, so each step checks its own result.
  kubectl -n "$NS" rollout restart deployment "$DEPLOYMENT" || return 1
  kubectl -n "$NS" rollout status deployment "$DEPLOYMENT" --timeout="$ROLLOUT_TIMEOUT"
}

# Warns if the deployment does not pass the key to the pods (a chart older than the fixed env entry).
# Reads only the variable names, never the value.
function check_deployment_env() {
  local env_names
  env_names=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" \
    -o jsonpath='{.spec.template.spec.containers[*].env[*].name}')
  if echo " $env_names " | grep -q " $ENV_NAME "; then
    echo "$DEPLOYMENT passes $ENV_NAME to its pods"
  else
    echo "WARNING: $DEPLOYMENT does not set $ENV_NAME, so the pods never read the key and direct_post.jwt"
    echo "         stays unavailable. Upgrade the inji-verify-service chart to a version that sets it."
  fi
}
