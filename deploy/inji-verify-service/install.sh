#!/bin/bash
# Installs all inji-verify-service helm charts
## Usage: ./install.sh [kubeconfig]

if [ $# -ge 1 ] ; then
  export KUBECONFIG=$1
fi

NS=injiverify
CHART_VERSION=1.0.0-rc.2-develop

echo Create $NS namespace
kubectl create ns $NS

function installing_inji-verify-service() {

  echo Istio label
  kubectl label ns $NS istio-injection=enabled --overwrite
  helm repo add inji https://inji.github.io/helm
  helm repo update

  echo Copy configmaps
  COPY_UTIL=../copy_cm_func.sh
  $COPY_UTIL configmap inji-stack-config default $NS

  echo "Do you have public domain & valid SSL? (Y/n) "
  echo "Y: if you have public domain & valid ssl certificate"
  echo "n: If you don't have a public domain and a valid SSL certificate. Note: It is recommended to use this option only in development environments."
  read -p "" flag

  if [ -z "$flag" ]; then
    echo "'flag' was provided; EXITING;"
    exit 1;
  fi
  ENABLE_INSECURE=''
  if [ "$flag" = "n" ]; then
    ENABLE_INSECURE='--set enable_insecure=true';
  fi

  DEFAULT_INJIVERIFY_HOST=$(kubectl get cm inji-stack-config -n config-server -o jsonpath={.data.injiverify-host})

  # Check if INJIVERIFY_HOST is present under configmap/inji-stack-config of configserver
  if echo "$DEFAULT_INJIVERIFY_HOST" | grep -q "INJIVERIFY_HOST"; then
    echo "INJIVERIFY_HOST is already present in configmap/inji-stack-config of configserver"
  else
    read -p "Please provide injiverifyhost (eg: injiverify.sandbox.xyz.net): " INJIVERIFY_HOST

    if [ -z "$INJIVERIFY_HOST" ]; then
      echo "INJIVERIFY Host not provided; EXITING;"
      exit 0
    fi    
  fi   

  CHK_INJIVERIFY_HOST=$(nslookup "$INJIVERIFY_HOST")
  if [ $? -gt 0 ]; then
    echo "InjiVERIFY Host does not exist; EXITING;"
    exit 0
  fi

  INJIVERIFY_HOST=$(kubectl get cm inji-stack-config -o jsonpath={.data.injiverify-host})

  read -p "INJI_KB_JWT_MAX_AGE_SECONDS [default: 600]: " INJI_KB_JWT_MAX_AGE_SECONDS
  INJI_KB_JWT_MAX_AGE_SECONDS=${INJI_KB_JWT_MAX_AGE_SECONDS:-600}

  read -p "INJI_X509_SAN_DNS_HOST [default: test.example.com]: " INJI_X509_SAN_DNS_HOST
  INJI_X509_SAN_DNS_HOST=${INJI_X509_SAN_DNS_HOST:-test.example.com}

  # Wrapping key for direct_post.jwt. Created only if missing; not part of the Helm chart, so helm upgrade
  # and helm uninstall never touch it.
  # Pass the names explicitly, so variables already exported in the caller's shell cannot send the secret
  # to another namespace than the one this script installs into.
  NS="$NS" SECRET_NAME=inji-verify-response-encryption DEPLOYMENT=inji-verify-service \
    "$(dirname "$0")/create-wrapping-key.sh"

  echo Installing inji-verify-service
  # These --set extraEnv[...] replace the whole extraEnv list in values.yaml (Helm does not merge lists),
  # so every entry there must also be set here.
  helm -n $NS install inji-verify-service inji/inji-verify-service \
    --version $CHART_VERSION  \
    --set extraEnv[0].name=INJI_VP_SUBMISSION_BASE_URL \
    --set extraEnv[0].value="https://${INJIVERIFY_HOST}/v1/verify" \
    --set extraEnv[1].name=INJI_DID_VERIFY_URI \
    --set extraEnv[1].value="did:web:${INJIVERIFY_HOST//:/\\:}:v1:verify" \
    --set extraEnv[2].name=INJI_DID_VERIFY_PUBLIC_KEY_URI \
    --set extraEnv[2].value="did:web:${INJIVERIFY_HOST//:/\\:}:v1:verify#key-0" \
    --set extraEnv[3].name=INJI_VERIFY_REDIRECT_URI \
    --set extraEnv[3].value="https://${INJIVERIFY_HOST}" \
    --set extraEnv[4].name=INJI_VERIFY_CLAIMS_WITH_META_DATA \
    --set-string extraEnv[4].value="_sd\,_sd_alg\,iss\,cnf\,sub\,aud\,exp\,nbf\,iat\,cti" \
    --set extraEnv[5].name=INJI_VERIFY_RESPONSE_CODE_EXPIRY_TIME_IN_MINS \
    --set-string extraEnv[5].value="5" \
    --set extraEnv[6].name=INJI_KB_JWT_MAX_AGE_SECONDS \
    --set-string extraEnv[6].value="${INJI_KB_JWT_MAX_AGE_SECONDS}" \
    --set extraEnv[7].name=INJI_X509_SAN_DNS_HOST \
    --set-string extraEnv[7].value="${INJI_X509_SAN_DNS_HOST}" \
    --set extraEnv[8].name=INJI_VERIFY_MSO_MDOC_CLAIMS_WITH_META_DATA \
    --set-string extraEnv[8].value="" \
    --set extraEnv[9].name=INJI_VERIFY_MSO_MDOC_MAX_SIZE \
    --set-string extraEnv[9].value="1048576" \
    --set extraEnv[10].name=INJI_VERIFY_MSO_MDOC_STRICT_PROFILE \
    --set-string extraEnv[10].value="false"

  kubectl -n $NS  get deploy -o name |  xargs -n1 -t  kubectl -n $NS rollout status

  echo Installed inji-verify-service service
  return 0
}

# set commands for error handling.
set -e
set -o errexit   ## set -e : exit the script if any statement returns a non-true return value
set -o nounset   ## set -u : exit the script if you try to use an uninitialised variable
set -o errtrace  # trace ERR through 'time command' and other functions
set -o pipefail  # trace ERR through pipes
installing_inji-verify-service   # calling function
