#!/bin/bash
# Replaces the direct_post.jwt wrapping key with a new one and restarts inji-verify-service.
# Run it at a quiet time: direct_post.jwt requests that are open during the rotation fail.
# For another namespace, secret or deployment name, set NS, SECRET_NAME, DEPLOYMENT (see wrapping-key-common.sh).
## Usage: [NS=<namespace>] [SECRET_NAME=<secret>] [DEPLOYMENT=<deployment>] ./rotate-wrapping-key.sh [kubeconfig]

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
  if deployment_exists; then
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
  secret_manifest_from_key | kubectl -n "$NS" replace -f - >/dev/null
  unset WRAPPING_KEY
  echo "Replaced the wrapping key in secret $SECRET_NAME"

  # Look again rather than reuse the earlier answer: the service may have been installed while the
  # confirmation prompt was waiting, and its pods would then keep the old key until restarted.
  if ! deployment_exists; then
    report_deployment_not_found
    return 0
  fi

  # Check again for the same reason: a deployment installed or upgraded during the prompt may read
  # another secret. Its message is shown only on failure; the check above already reported success.
  local env_check
  if ! env_check=$(check_deployment_env); then
    echo "$env_check"
    echo "ERROR: secret $SECRET_NAME now holds a new key, but $DEPLOYMENT does not read it, so it is"
    echo "       not restarted. Check SECRET_NAME and the deployment's env, then restart the deployment."
    exit 1
  fi

  if ! restart_deployment; then
    echo "ERROR: the restart of $DEPLOYMENT did not finish within $ROLLOUT_TIMEOUT."
    echo "       The secret already holds the new key. With the RollingUpdate strategy, the old pods keep"
    echo "       serving with the old key; with Recreate, they are stopped and the service is down."
    echo "       Check the pods, then restart the deployment (do not run this script again; it would"
    echo "       generate yet another key):"
    print_restart_commands
    exit 1
  fi
  echo "Rotated the wrapping key; the pods of $DEPLOYMENT now read the new key"
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
rotating_wrapping_key   # calling function
