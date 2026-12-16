#!/bin/bash
# Shared by create-wrapping-key.sh and rotate-wrapping-key.sh. Not meant to be run on its own.
#
# The wrapping key is the AES-256 key that wraps the per-request direct_post.jwt private keys stored in the DB.
# It must be base64 of exactly 32 bytes: with any other value the service fails at startup.
# The chart mounts the secret read-only at MOUNT_PATH; the service reads the key only from there, and fails at
# startup if the secret is missing or if ENV_NAME is set anywhere (for example by hand in Rancher).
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
ENV_NAME=INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY   # must never be set: the service refuses to start
MOUNT_PATH=/etc/inji-verify/response-encryption   # fixed in the chart and in verify-service (WrappingKeyConfig)
KEY_FILE=wrapping-key                             # the file under MOUNT_PATH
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

# Lists, one per line, every place that sets ENV_NAME in the service container: env entries and envFrom
# configmaps or secrets whose key, after the envFrom prefix, gives that name. Prints only names and sources,
# never a value. Prints
# nothing if the variable is not set. Returns non-zero, after a message on stderr, if it cannot read them.
function env_var_sources() {
  local entries refs kind name prefix key_name keys
  entries=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o go-template="$(container_template \
    '{{range .env}}{{if eq .name "'"$ENV_NAME"'"}}{{if .valueFrom}}{{if .valueFrom.secretKeyRef}}env entry from secret {{.valueFrom.secretKeyRef.name}}{{else}}env entry from a configmap or field{{end}}{{else}}env entry with a literal value{{end}}{{"\n"}}{{end}}{{end}}')") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS" >&2; return 1;
  }
  refs=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o go-template="$(container_template \
    '{{range .envFrom}}{{if .configMapRef}}configmap {{.configMapRef.name}} {{if .prefix}}{{.prefix}}{{end}}{{"\n"}}{{end}}{{if .secretRef}}secret {{.secretRef.name}} {{if .prefix}}{{.prefix}}{{end}}{{"\n"}}{{end}}{{end}}')") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS" >&2; return 1;
  }
  [ -n "$entries" ] && printf '%s\n' "$entries"
  while read -r kind name prefix; do
    [ -z "$kind" ] && continue
    # Kubernetes names each variable <prefix><key>, so look for the key that gives ENV_NAME.
    if [ -n "$prefix" ]; then
      [ "${ENV_NAME#"$prefix"}" = "$ENV_NAME" ] && continue   # ENV_NAME does not start with this prefix
      key_name=${ENV_NAME#"$prefix"}
    else
      key_name=$ENV_NAME
    fi
    # Prints the keys only; the values never leave kubectl.
    keys=$(kubectl -n "$NS" get "$kind" "$name" --ignore-not-found \
      -o go-template='{{range $k, $v := .data}}{{$k}}{{"\n"}}{{end}}') || {
      echo "ERROR: cannot read $kind $name in namespace $NS" >&2; return 1;
    }
    if [ -n "$key_name" ] && printf '%s\n' "$keys" | grep -qxF "$key_name"; then
      if [ -n "$prefix" ]; then
        echo "envFrom $kind $name (key $key_name with prefix $prefix)"
      else
        echo "envFrom $kind $name"
      fi
    fi
  done <<< "$refs"
  return 0
}

# Wraps a go-template body so that it runs on the service container only.
function container_template() {
  printf '{{range .spec.template.spec.containers}}{{if eq .name "%s"}}%s{{end}}{{end}}' "$CONTAINER" "$1"
}

# Checks that the service container mounts key SECRET_KEY of secret SECRET_NAME, not optional, at
# MOUNT_PATH, where the service reads the key. Returns 0 if it does; 3, after a message, if nothing is
# mounted there (a chart older than the one that mounts the key); 1, after a message, if something else is
# mounted there. Exits if the deployment cannot be read.
function check_deployment_mount() {
  local volume details secret_name item_key optional
  volume=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o go-template="$(container_template \
    '{{range .volumeMounts}}{{if eq .mountPath "'"$MOUNT_PATH"'"}}{{.name}}{{"\n"}}{{end}}{{end}}')") || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS"; exit 1;
  }
  volume=$(printf '%s\n' "$volume" | sed '/^$/d' | head -n 1)
  if [ -z "$volume" ]; then
    echo "$DEPLOYMENT does not mount the wrapping key at $MOUNT_PATH: its inji-verify-service chart is older"
    echo "than the one that reads the key from the secret."
    return 3
  fi
  details=$(kubectl -n "$NS" get deployment "$DEPLOYMENT" -o go-template='{{range .spec.template.spec.volumes}}{{if eq .name "'"$volume"'"}}{{if .secret}}{{.secret.secretName}}|{{if .secret.items}}{{range .secret.items}}{{if eq .path "'"$KEY_FILE"'"}}{{.key}}{{end}}{{end}}{{else}}'"$KEY_FILE"'{{end}}|{{.secret.optional}}{{else}}not-a-secret{{end}}{{end}}{{end}}') || {
    echo "ERROR: cannot read deployment $DEPLOYMENT in namespace $NS"; exit 1;
  }
  if [ "$details" = "not-a-secret" ] || [ -z "$details" ]; then
    echo "$DEPLOYMENT mounts volume '$volume' at $MOUNT_PATH, which is not a secret. Use the chart's mount."
    return 1
  fi
  IFS='|' read -r secret_name item_key optional <<< "$details"
  if [ "$secret_name" != "$SECRET_NAME" ] || [ "$item_key" != "$SECRET_KEY" ]; then
    echo "$DEPLOYMENT mounts key '$item_key' of secret '$secret_name' at $MOUNT_PATH, not key '$SECRET_KEY' of"
    echo "secret '$SECRET_NAME'. Set SECRET_NAME to the chart's responseEncryption.wrappingKeySecret."
    return 1
  fi
  if [ "$optional" = "true" ]; then
    echo "$DEPLOYMENT mounts secret $SECRET_NAME with optional: true. Use the chart's mount, which requires it."
    return 1
  fi
  echo "$DEPLOYMENT mounts the wrapping key from secret $SECRET_NAME"
  return 0
}

# Checks that nothing sets ENV_NAME in the service container: the service reads the key only from the
# mounted file and refuses to start while the variable is set. IGNORE_SOURCE, when given, is one line of
# env_var_sources to accept (the entry an older chart sets itself). Returns 1, after a message listing
# the sources, if the variable is set. Exits if the deployment cannot be read.
function check_env_not_set() {
  local ignore_source=${1:-} sources
  sources=$(env_var_sources) || exit 1
  if [ -n "$ignore_source" ]; then
    sources=$(printf '%s\n' "$sources" | grep -vxF "$ignore_source" || true)
  fi
  sources=$(printf '%s\n' "$sources" | sed '/^$/d')
  if [ -z "$sources" ]; then
    return 0
  fi
  echo "$ENV_NAME is set in container $CONTAINER of $DEPLOYMENT:"
  printf '%s\n' "$sources" | sed 's/^/  - /'
  echo "The service reads the key only from the mounted secret and fails at startup while this variable is"
  echo "set. Remove it (Rancher: the deployment's environment variables; Helm values: extraEnv, extraEnvVars;"
  echo "and the configmaps or secrets listed)."
  return 1
}
