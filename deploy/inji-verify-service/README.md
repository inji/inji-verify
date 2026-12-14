# inji verify service

## Install
```
./install.sh
```

## Restart
```
./restart.sh
```

## Delete
```
./delete.sh
```

## Response-encryption wrapping key (`direct_post.jwt`)

For OpenID4VP `direct_post.jwt`, the service creates a new key pair for each VP request and saves the private key in the DB, wrapped with one AES-256 key (the **wrapping key**). A copy of the DB alone therefore does not expose usable keys.

The wrapping key is kept in the Kubernetes secret `inji-verify-response-encryption` (key `wrapping-key`). The Helm chart passes it to every pod as `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY`. The secret is not part of the chart, so `helm upgrade` and `helm uninstall` never change or delete it.

> **The value must be base64 of exactly 32 bytes.** Create it only with the scripts below, or with `openssl rand -base64 32`. Without the secret, only `direct_post.jwt` is unavailable (`RESPONSE_ENCRYPTION_NOT_CONFIGURED`). With a wrong value (for example `openssl rand -hex 32`), the service fails at startup and every endpoint is down.

Do not print the key, put it in values files or commit it anywhere. All replicas must use the same key, which they do when they read it from this one secret.

| Script | What it does |
|---|---|
| `./create-wrapping-key.sh [kubeconfig]` | Creates the secret if it does not exist; otherwise does nothing and says so. Checks the key, restarts `inji-verify-service` if it is running and waits for it, and warns if the deployment does not pass the key to its pods. Re-running it never changes the key. |
| `./rotate-wrapping-key.sh [kubeconfig]` | Checks that the deployment reads this secret, asks for confirmation, replaces the key with a new, checked one and restarts `inji-verify-service`. |

Both scripts default to namespace `injiverify`, secret `inji-verify-response-encryption` and deployment `inji-verify-service`. If the service runs in another namespace, the chart sets `responseEncryption.wrappingKeySecret`, or the release has another name, set `NS`, `SECRET_NAME` or `DEPLOYMENT`, and use the same values for creation and rotation:

```bash
NS=verify-qa SECRET_NAME=my-wrapping-key DEPLOYMENT=my-verify-service ./create-wrapping-key.sh [kubeconfig]
```

### Fresh install

`install.sh` runs `create-wrapping-key.sh` before `helm install`. Nothing else to do.

### Existing installations

`install.sh` is for fresh installs only; do not re-run it on an installed environment. Once per environment (dev, QA, prod, API-test, or any namespace deployed with your own scripts or GitOps):

1. Upgrade the `inji-verify-service` chart to a version that sets `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY`. This is safe before the secret exists: the reference is optional, so the pods start without the key.
2. Run `./create-wrapping-key.sh [kubeconfig]`, with `NS`, `SECRET_NAME` (if the chart overrides `responseEncryption.wrappingKeySecret`) and `DEPLOYMENT` (if the release is not named `inji-verify-service`) when they differ from the defaults. It creates the secret, restarts the pods and confirms that they read the key.

### Changing the key (rotation)

**When:** the key may have leaked (a log, a screenshot, a values file), someone who could read secrets in the `injiverify` namespace leaves, or your security policy requires it.

**How:** at a quiet time, run `./rotate-wrapping-key.sh [kubeconfig]`. It uses `kubectl replace`, not `kubectl apply`: `apply` saves the key in the `kubectl.kubernetes.io/last-applied-configuration` annotation, which `kubectl describe` prints.

**Impact:** a `direct_post.jwt` request created before or during the restart and submitted after it fails with `RESPONSE_ENCRYPTION_KEY_UNAVAILABLE`, and the user scans the QR code again. The window is the restart time plus up to 5 minutes (the request lifetime). `direct_post` and `dc_api` are not affected. Normal pod restarts and redeploys keep the existing secret, so they never change the key.

**If the secret is managed by GitOps** (for example Argo CD or Sealed Secrets), rotate it there instead: the next sync would put the old key back, and `kubectl replace` also drops labels and annotations that such tooling adds. The pods read the key only at startup, so once GitOps has synced the new secret, restart the deployment and wait for it in the same Kubernetes context (do not run `rotate-wrapping-key.sh`, which would generate another key). Set `NS` and `DEPLOYMENT` to the environment's namespace and deployment first:

```bash
NS=injiverify DEPLOYMENT=inji-verify-service   # change to the environment's values
kubectl -n "$NS" rollout restart deployment "$DEPLOYMENT"
kubectl -n "$NS" rollout status deployment "$DEPLOYMENT" --timeout=10m
```

**If the new pods do not start:** the secret already holds the new key. With the chart's default `RollingUpdate` strategy, the old pods keep serving with the old key; with `updateStrategy.type: Recreate`, the old pods are stopped first, so the service is down until new pods start. Check the pods, then restart the deployment with the commands the script prints; do not run the script again, which would generate yet another key. Do not keep the old key to roll back to: if you rotated because of a leak, putting it back undoes the rotation.
