#!/bin/bash
# Creates the direct_post.jwt wrapping-key secret, if it does not exist yet, then checks the deployment.
# Safe to re-run: an existing key is never changed. To change the key, use rotate-wrapping-key.sh.
# Run it BEFORE installing or upgrading the inji-verify-service chart: the chart mounts the secret and its
# pods do not start without it.
# For another namespace, secret or deployment name, set NS, SECRET_NAME, DEPLOYMENT (see wrapping-key-common.sh).
## Usage: [NS=<namespace>] [SECRET_NAME=<secret>] [DEPLOYMENT=<deployment>] ./create-wrapping-key.sh [kubeconfig]

if [ $# -ge 1 ] ; then
  export KUBECONFIG=$1
fi

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
source "$SCRIPT_DIR/wrapping-key-common.sh"

function creating_wrapping_key() {
  local created=no mount_rc=0
  if secret_exists; then
    echo "Secret $SECRET_NAME already exists in namespace $NS; keeping the current wrapping key"
  else
    echo "Creating secret $SECRET_NAME in namespace $NS"
    generate_wrapping_key
    secret_manifest_from_key | kubectl -n "$NS" create -f - >/dev/null
    unset WRAPPING_KEY
    echo "Created secret $SECRET_NAME"
    created=yes
  fi

  if ! deployment_exists; then
    report_deployment_not_found
    return 0
  fi

  check_deployment_mount || mount_rc=$?

  if [ "$mount_rc" -eq 3 ]; then
    # A chart that does not mount the key yet. A pre-release build of it may pass the key itself as ENV_NAME
    # from this secret; the chart upgrade removes that entry. Anything else that sets the variable stays after
    # the upgrade, because helm upgrade keeps changes made outside Helm, and the new pods would fail at startup.
    local own_entry="env entry from secret $SECRET_NAME"
    if ! check_env_not_set "$own_entry"; then
      echo "ERROR: remove $ENV_NAME as listed above, then upgrade the inji-verify-service chart."
      exit 1
    fi
    if env_var_sources | grep -qxF "$own_entry"; then
      # The script cannot tell whether the chart or an operator added this entry, so list it either way.
      echo "WARNING: $ENV_NAME is set in container $CONTAINER of $DEPLOYMENT:"
      echo "  - $own_entry"
      echo "If the chart sets it, the upgrade removes it. If it was added outside the chart (Rancher, or"
      echo "extraEnv/extraEnvVars in the Helm values), remove it before the upgrade: the new pods fail at startup"
      echo "while it is set. Run this script again after the upgrade to confirm that it is gone."
    fi
    echo "Next: upgrade the inji-verify-service chart. Its pods read the key from secret $SECRET_NAME."
    return 0
  fi
  if [ "$mount_rc" -ne 0 ]; then
    echo "ERROR: see above; the pods do not read the key in secret $SECRET_NAME."
    exit 1
  fi
  if ! check_env_not_set; then
    echo "ERROR: the pods of $DEPLOYMENT fail at startup until $ENV_NAME is removed as listed above."
    exit 1
  fi

  # A new secret: pods that were waiting for it start on their own; restart to make sure and to wait for them.
  if [ "$created" = "yes" ]; then
    if ! restart_deployment; then
      echo "ERROR: the restart of $DEPLOYMENT did not finish within $ROLLOUT_TIMEOUT."
      echo "       The secret is created. Check the pods, then restart the deployment:"
      print_restart_commands
      exit 1
    fi
  fi
  echo "$DEPLOYMENT reads the wrapping key only from secret $SECRET_NAME"
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
creating_wrapping_key   # calling function
