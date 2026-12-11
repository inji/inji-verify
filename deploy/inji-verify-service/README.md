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

The wrapping key is kept in the Kubernetes secret `inji-verify-response-encryption` (key `wrapping-key`, base64 of 32 random bytes). The Helm chart passes it to every pod as `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY`.

### Creating the secret

`install.sh` creates the secret before `helm install`, only if it does not exist yet. Re-running `install.sh` keeps the current key. The secret is not part of the Helm chart, so `helm upgrade` and `helm uninstall` never change or delete it.

If you deploy without `install.sh` (your own scripts or GitOps), create the secret once per namespace, before or after installing the chart:

```bash
if ! kubectl -n injiverify get secret inji-verify-response-encryption >/dev/null 2>&1; then
  WRAPPING_KEY=$(openssl rand -base64 32) && [ -n "$WRAPPING_KEY" ] && \
    kubectl -n injiverify create secret generic inji-verify-response-encryption \
      --from-literal=wrapping-key="$WRAPPING_KEY"
  unset WRAPPING_KEY
fi
```

If the secret was created after the pods started, restart them so they read it:

```bash
kubectl -n injiverify rollout restart deployment/inji-verify-service
```

Without the secret the service still starts and `direct_post` and `dc_api` work as usual; only `direct_post.jwt` requests are rejected with `RESPONSE_ENCRYPTION_NOT_CONFIGURED`.

Do not print the key, put it in values files or commit it anywhere. All replicas must use the same key, which they do when they read it from this one secret.

### Changing the key (rotation)

```bash
WRAPPING_KEY=$(openssl rand -base64 32) && [ -n "$WRAPPING_KEY" ] && \
  kubectl -n injiverify create secret generic inji-verify-response-encryption \
    --from-literal=wrapping-key="$WRAPPING_KEY" \
    --dry-run=client -o yaml | kubectl apply -f - && \
  kubectl -n injiverify rollout restart deployment/inji-verify-service
unset WRAPPING_KEY
```

Impact: private keys already wrapped with the previous key can no longer be read. This affects only `direct_post.jwt` VP requests that are open at that moment (at most 5 minutes old); the user scans the QR code again. All other requests are unaffected. Normal pod restarts and redeploys keep the existing secret, so they never change the key.
