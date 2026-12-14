#!/bin/bash
# Shared by create-wrapping-key.sh and rotate-wrapping-key.sh. Not meant to be run on its own.
#
# The wrapping key is the AES-256 key that wraps the per-request direct_post.jwt private keys stored in the DB.
# It must be base64 of exactly 32 bytes: with any other value the service fails at startup.
#
# Override with environment variables when the installation differs from the defaults:
#   NS           namespace of inji-verify-service           (default: injiverify)
#   SECRET_NAME  the chart's responseEncryption.wrappingKeySecret (default: inji-verify-response-encryption)
#   DEPLOYMENT   the service's deployment, named after the Helm release (default: inji-verify-service)
# Example: NS=verify-qa SECRET_NAME=my-wrapping-key ./create-wrapping-key.sh [kubeconfig]

NS=${NS:-injiverify}
SECRET_NAME=${SECRET_NAME:-inji-verify-response-encryption}
SECRET_KEY=wrapping-key
DEPLOYMENT=${DEPLOYMENT:-inji-verify-service}
CONTAINER=inji-verify-service   # fixed in the chart, whatever the release name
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

# Succeeds if the resource exists, fails if it does not. Exits on any other error (no access, cluster
# unreachable), so that such an error is never taken to mean "not found".
function resource_exists() {
  local kind=$1 name=$2 found
  found=$(kubectl -n "$NS" get "$kind" "$name" --ignore-not-found -o name) || {
    echo "ERROR: cannot look up $kind $name in namespace $NS"
    exit 1
  }
  [ -n "$found" ]
}

function secret_exists() {
  resource_exists secret "$SECRET_NAME"
}

function deployment_exists() {
  resource_exists deployment "$DEPLOYMENT"
}

# Says plainly that the deployment was not found, since the pods of a deployment under another name
# would never get the key.
function report_deployment_not_found() {
  echo "No deployment $DEPLOYMENT in namespace $NS. If inji-verify-service is installed under another name,"
  echo "set DEPLOYMENT (and NS) and run this script again; otherwise its pods read the key when they start."
}

# Prints the Secret manifest holding WRAPPING_KEY, to pipe into "kubectl create -f -" or "kubectl replace -f -".
# The key goes through stdin, never the command line, so it does not show in the process list or in command
# auditing. printf is a shell builtin, so it does not start a process with the key in its arguments.
function secret_manifest_from_key() {
  local encoded
  encoded=$(printf '%s' "$WRAPPING_KEY" | openssl base64 -A) || { echo "ERROR: cannot encode the wrapping key" >&2; exit 1; }
  printf 'apiVersion: v1\nkind: Secret\ntype: Opaque\nmetadata:\n  name: %s\n  namespace: %s\ndata:\n  %s: %s\n' \
    "$SECRET_NAME" "$NS" "$SECRET_KEY" "$encoded"
}

# Prints the commands that restart the selected deployment, for the user to run after fixing a failed rollout.
function print_restart_commands() {
  # A kubeconfig given as the script's argument is exported only inside the script; without it, the
  # commands would run against whatever cluster the user's shell points at.
  if [ -n "${KUBECONFIG:-}" ]; then
    printf '  export KUBECONFIG=%q\n' "$KUBECONFIG"
  fi
  printf '  kubectl -n %q rollout restart deployment %q\n' "$NS" "$DEPLOYMENT"
  printf '  kubectl -n %q rollout status deployment %q --timeout=%q\n' "$NS" "$DEPLOYMENT" "$ROLLOUT_TIMEOUT"
}

# Restarts the deployment and waits for it. Returns non-zero if the rollout does not finish in time.
function restart_deployment() {
  echo "Restarting $DEPLOYMENT so the pods read the key"
  # Called inside "if !", where set -e is off, so each step checks its own result.
  kubectl -n "$NS" rollout restart deployment "$DEPLOYMENT" || return 1
  kubectl -n "$NS" rollout status deployment "$DEPLOYMENT" --timeout="$ROLLOUT_TIMEOUT"
}

# Checks that the service container passes key SECRET_KEY of secret SECRET_NAME to its pods as ENV_NAME, and
# sets ENV_NAME only once: with a second entry (for example a literal value in extraEnv or extraEnvVars),
# Kubernetes uses the later one, and the pods would not use the secret. Reads only names and the secret
# reference, never the value. Returns non-zero, after a message, if the check fails.
function check_deployment_env() {
  local entry_path entry_names entry_count env_path ref_name ref_key
  entry_path="{.spec.template.spec.containers[?(@.name==\"$CONTAINER\")].env[?(@.name==\"$ENV_NAME\")]"
  entry_names=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o jsonpath="$entry_path.name}") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS"; exit 1;
  }
  entry_count=$(echo "$entry_names" | wc -w | tr -d ' ')
  if [ "$entry_count" -gt 1 ]; then
    echo "$ENV_NAME is set $entry_count times in container $CONTAINER of $DEPLOYMENT. Kubernetes uses the"
    echo "last entry, so the pods may not read the key from secret $SECRET_NAME. Remove $ENV_NAME from extraEnv"
    echo "and extraEnvVars in the environment's Helm values; the chart already sets it."
    return 1
  fi
  env_path="$entry_path.valueFrom.secretKeyRef"
  ref_name=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o jsonpath="$env_path.name}") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS"; exit 1;
  }
  ref_key=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o jsonpath="$env_path.key}") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS"; exit 1;
  }
  if [ "$entry_count" -eq 0 ]; then
    echo "$DEPLOYMENT does not set $ENV_NAME, so the pods never get the key and direct_post.jwt"
    echo "stays unavailable. Upgrade the inji-verify-service chart to a version that sets it."
    return 1
  fi
  if [ -z "$ref_name" ]; then
    echo "$DEPLOYMENT sets $ENV_NAME to a value instead of reading it from secret $SECRET_NAME."
    echo "Remove $ENV_NAME from extraEnv and extraEnvVars in the environment's Helm values; the chart already sets it."
    return 1
  fi
  if [ "$ref_name" != "$SECRET_NAME" ] || [ "$ref_key" != "$SECRET_KEY" ]; then
    echo "$DEPLOYMENT reads $ENV_NAME from key '$ref_key' of secret '$ref_name', not from key"
    echo "'$SECRET_KEY' of secret '$SECRET_NAME'. Set SECRET_NAME to the chart's responseEncryption.wrappingKeySecret."
    return 1
  fi
  echo "$DEPLOYMENT reads $ENV_NAME from secret $SECRET_NAME"
}
