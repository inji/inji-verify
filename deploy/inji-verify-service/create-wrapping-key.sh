#!/bin/bash
# Creates the direct_post.jwt wrapping-key secret, if it does not exist yet.
# Safe to re-run: an existing key is never changed. To change the key, use rotate-wrapping-key.sh.
# For another namespace, secret or deployment name, set NS, SECRET_NAME, DEPLOYMENT (see wrapping-key-common.sh).
## Usage: [NS=<namespace>] [SECRET_NAME=<secret>] [DEPLOYMENT=<deployment>] ./create-wrapping-key.sh [kubeconfig]

if [ $# -ge 1 ] ; then
  export KUBECONFIG=$1
fi

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
source "$SCRIPT_DIR/wrapping-key-common.sh"

function report_deployment_env() {
  if check_deployment_env; then
    echo "$DEPLOYMENT reads $ENV_NAME from key $SECRET_KEY of secret $SECRET_NAME"
  else
    echo "WARNING: see above; the pods do not read the key in secret $SECRET_NAME."
  fi
}

function creating_wrapping_key() {
  if secret_exists; then
    echo "Secret $SECRET_NAME already exists in namespace $NS; keeping the current wrapping key"
    if deployment_exists; then
      report_deployment_env
    fi
    return 0
  fi

  echo "Creating secret $SECRET_NAME in namespace $NS"
  generate_wrapping_key
  secret_manifest_from_key | kubectl -n "$NS" create -f - >/dev/null
  unset WRAPPING_KEY
  echo "Created secret $SECRET_NAME"

  if ! deployment_exists; then
    report_deployment_not_found
    return 0
  fi

  if ! restart_deployment; then
    echo "ERROR: the restart of $DEPLOYMENT did not finish within $ROLLOUT_TIMEOUT."
    echo "       The secret is created. Check the pods, then restart the deployment:"
    print_restart_commands
    exit 1
  fi
  report_deployment_env
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
creating_wrapping_key   # calling function
