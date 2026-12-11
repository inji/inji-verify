#!/bin/bash
# Replaces the direct_post.jwt wrapping key with a new one and restarts inji-verify-service.
# Run it at a quiet time: direct_post.jwt requests that are open during the rotation fail.
# For another namespace or secret name, set NS and SECRET_NAME (see wrapping-key-common.sh).
## Usage: [NS=<namespace>] [SECRET_NAME=<secret>] ./rotate-wrapping-key.sh [kubeconfig]

if [ $# -ge 1 ] ; then
  export KUBECONFIG=$1
fi

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
source "$SCRIPT_DIR/wrapping-key-common.sh"

function rotating_wrapping_key() {
  if ! secret_exists; then
    echo "Secret $SECRET_NAME does not exist in namespace $NS; nothing to rotate."
    echo "Run ./create-wrapping-key.sh instead, or set SECRET_NAME and NS to match the installation."
    exit 1
  fi

  # Rotating a secret the pods do not read would leave the active key in place, so stop here.
  local deployment_installed=false
  if deployment_exists; then
    deployment_installed=true
    if ! check_deployment_env; then
      echo "ERROR: not rotating, because $DEPLOYMENT would keep using its current key."
      exit 1
    fi
  fi

  echo "This replaces the wrapping key in secret $SECRET_NAME (namespace $NS) and restarts $DEPLOYMENT."
  echo "direct_post.jwt requests created before or during the restart and submitted after it will fail,"
  echo "and those users will need to scan the QR code again. direct_post and dc_api are not affected."
  read -p "Continue? (Y/n) " yn
  if [ "$yn" != "Y" ]; then
    echo "Not rotating the key"
    return 0
  fi

  generate_wrapping_key
  # kubectl replace, not apply: apply saves the whole secret, key included, in the
  # kubectl.kubernetes.io/last-applied-configuration annotation, which kubectl describe prints.
  kubectl -n "$NS" create secret generic "$SECRET_NAME" \
    --from-literal="$SECRET_KEY=$WRAPPING_KEY" --dry-run=client -o yaml \
    | kubectl -n "$NS" replace -f - >/dev/null
  unset WRAPPING_KEY
  echo "Replaced the wrapping key in secret $SECRET_NAME"

  if [ "$deployment_installed" != "true" ]; then
    echo "$DEPLOYMENT is not installed; its pods will read the new key when they start"
    return 0
  fi

  if ! restart_deployment; then
    echo "ERROR: the restart of $DEPLOYMENT did not finish within $ROLLOUT_TIMEOUT."
    echo "       The old pods keep serving with the old key. Check the pods, then run this script again."
    exit 1
  fi
  echo "Rotated the wrapping key"
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
rotating_wrapping_key   # calling function
