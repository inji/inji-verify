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

The wrapping key is kept in the Kubernetes secret `inji-verify-response-encryption` (key `wrapping-key`). The Helm chart mounts it read-only into every pod at `/etc/inji-verify/response-encryption/wrapping-key`, and **the service reads the key only from that file**. The secret is not part of the chart, so `helm upgrade` and `helm uninstall` never change or delete it.

The service enforces this at startup in every profile. Turning on the `local` profile in a deployment (for example `active_profile_env=local` in Rancher) changes nothing, because the mounted key file exists:

| Situation | Result |
|---|---|
| Secret missing | The pod does not start (`FailedMount`): the chart's mount is required. |
| `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY` or `inji.verify.response-encryption.wrapping-key` set anywhere (Rancher, `extraEnv`/`extraEnvVars`, a configmap, a values file, the config server) | The service fails at startup with a message naming the variable. The key can no longer be set or changed by hand. |
| Key in the file is not base64 of exactly 32 bytes, or is a key published in this repository | The service fails at startup. |

Only a standalone developer run with the `local` profile, where `/etc/inji-verify/response-encryption/wrapping-key` does not exist, may set the key through the property or variable (see `application-local.properties`, which also supplies a published dev default used only there).

> **Create the key only with the scripts below.** Do not print it, put it in values files or commit it anywhere. All replicas use the same key because they mount the same secret.

| Script | What it does |
|---|---|
| `./create-wrapping-key.sh [kubeconfig]` | Creates the secret if it does not exist; otherwise keeps the current key and says so. Then checks the deployment: it fails if the deployment mounts another secret or if `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY` is still set anywhere in it (env entries, or `envFrom` configmaps and secrets), and says when the chart still has to be upgraded. After creating the secret, it restarts `inji-verify-service` and waits for it. Re-running it never changes the key. |
| `./rotate-wrapping-key.sh [kubeconfig]` | Checks that the deployment mounts this secret and that the variable is not set, asks for confirmation, replaces the key with a new, checked one and restarts `inji-verify-service`. |

Both scripts default to namespace `injiverify`, secret `inji-verify-response-encryption` and deployment `inji-verify-service`. If the service runs in another namespace, the chart sets `responseEncryption.wrappingKeySecret`, or the release has another name, set `NS`, `SECRET_NAME` or `DEPLOYMENT`, and use the same values for creation and rotation:

```bash
NS=verify-qa SECRET_NAME=my-wrapping-key DEPLOYMENT=my-verify-service ./create-wrapping-key.sh [kubeconfig]
```

### Fresh install

`install.sh` runs `create-wrapping-key.sh` before `helm install`. Nothing else to do.

### Existing installations (upgrade note)

> **Every environment (dev-int, QA, prod, API-test, or any namespace deployed with your own scripts or GitOps) must have the secret before the chart is upgraded.** The new chart's pods do not start without it.

`install.sh` is for fresh installs only; do not re-run it on an installed environment. Once per environment, in this order:

1. Run `./create-wrapping-key.sh [kubeconfig]`, with `NS`, `SECRET_NAME` (if the chart overrides `responseEncryption.wrappingKeySecret`) and `DEPLOYMENT` (if the release is not named `inji-verify-service`) when they differ from the defaults. It creates the secret if needed, keeps an existing one, and lists any place that still sets `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY`.
2. Remove every `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY` the script lists: a variable added by hand in Rancher (as in dev-int), `extraEnv`/`extraEnvVars` in the environment's Helm values, or a key in a configmap or secret used through `envFrom`. Do this before the upgrade: `helm upgrade` keeps changes made outside Helm, such as a variable added in Rancher, and the new pods would fail at startup. An entry read from the wrapping-key secret itself is listed as a warning, because the script cannot tell whether a pre-release chart or an operator added it: remove it too unless the chart sets it. Also remove `inji.verify.response-encryption.wrapping-key` from the config server and any other application configuration source. The script does not check these, and the service refuses to start while the property is set.
3. Upgrade the `inji-verify-service` chart. The pods read the key from the mounted secret.
4. Run `./create-wrapping-key.sh [kubeconfig]` again. It changes nothing and confirms that the deployment mounts the secret and that the variable is not set.

If the secret was created by hand with a key that was ever typed or shared, rotate it once the upgrade is done: run `./rotate-wrapping-key.sh`, or, for a secret managed by GitOps, follow the GitOps procedure in [Changing the key (rotation)](#changing-the-key-rotation) instead. A secret created by `create-wrapping-key.sh` already holds a new random key.

### Changing the key (rotation)

**When:** the key may have leaked (a log, a screenshot, a values file), someone who could read secrets in the `injiverify` namespace leaves, or your security policy requires it.

**How:** at a quiet time, run `./rotate-wrapping-key.sh [kubeconfig]`. It uses `kubectl replace`, not `kubectl apply`: `apply` saves the key in the `kubectl.kubernetes.io/last-applied-configuration` annotation, which `kubectl describe` prints.

**Impact:** a `direct_post.jwt` request created before or during the restart and submitted after it fails with `RESPONSE_ENCRYPTION_KEY_UNAVAILABLE`, and the user scans the QR code again. The window is the restart time plus up to 5 minutes (the request lifetime). `direct_post` and `dc_api` are not affected. Normal pod restarts and redeploys keep the existing secret, so they never change the key.

**If the secret is managed by GitOps** (for example Argo CD or Sealed Secrets), rotate it there instead: the next sync would put the old key back, and `kubectl replace` also drops labels and annotations that such tooling adds. The pods read the mounted key only at startup, so once GitOps has synced the new secret, restart the deployment and wait for it in the same Kubernetes context (do not run `rotate-wrapping-key.sh`, which would generate another key). Set `NS` and `DEPLOYMENT` to the environment's namespace and deployment first:

```bash
NS=injiverify DEPLOYMENT=inji-verify-service   # change to the environment's values
kubectl -n "$NS" rollout restart deployment "$DEPLOYMENT"
kubectl -n "$NS" rollout status deployment "$DEPLOYMENT" --timeout=10m
```

**If the new pods do not start:** the secret already holds the new key. With the chart's default `RollingUpdate` strategy, the old pods keep serving with the old key; with `updateStrategy.type: Recreate`, the old pods are stopped first, so the service is down until new pods start. Check the pods, then restart the deployment with the commands the script prints; do not run the script again, which would generate yet another key. Do not keep the old key to roll back to: if you rotated because of a leak, putting it back undoes the rotation.
