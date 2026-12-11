#!/bin/bash
# Creates the direct_post.jwt wrapping-key secret, if it does not exist yet.
# Safe to re-run: an existing key is never changed. To change the key, use rotate-wrapping-key.sh.
# For another namespace or secret name, set NS and SECRET_NAME (see wrapping-key-common.sh).
## Usage: [NS=<namespace>] [SECRET_NAME=<secret>] ./create-wrapping-key.sh [kubeconfig]

if [ $# -ge 1 ] ; then
  export KUBECONFIG=$1
fi

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
source "$SCRIPT_DIR/wrapping-key-common.sh"

function warn_if_deployment_env_wrong() {
  if ! check_deployment_env; then
    echo "WARNING: see above; the pods do not read the key in secret $SECRET_NAME."
  fi
}

function creating_wrapping_key() {
  if secret_exists; then
    echo "Secret $SECRET_NAME already exists in namespace $NS; keeping the current wrapping key"
    if deployment_exists; then
      warn_if_deployment_env_wrong
    fi
    return 0
  fi

  echo "Creating secret $SECRET_NAME in namespace $NS"
  generate_wrapping_key
  kubectl -n "$NS" create secret generic "$SECRET_NAME" \
    --from-literal="$SECRET_KEY=$WRAPPING_KEY" >/dev/null
  unset WRAPPING_KEY
  echo "Created secret $SECRET_NAME"

  if ! deployment_exists; then
    echo "$DEPLOYMENT is not installed yet; its pods will read the key when they start"
    return 0
  fi

  if ! restart_deployment; then
    echo "ERROR: the restart of $DEPLOYMENT did not finish within $ROLLOUT_TIMEOUT."
    echo "       The secret is created. Check the pods, then run ./restart.sh."
    exit 1
  fi
  warn_if_deployment_env_wrong
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
creating_wrapping_key   # calling function
