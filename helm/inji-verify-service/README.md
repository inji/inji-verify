# inji verify service

Helm chart for installing inji verify service.

## TL;DR

```console
$ helm repo add inji https://inji.github.io
$ helm install my-release inji/inji-verify-service
```

## Secrets

| Secret | Key | Environment variable | Required |
|---|---|---|---|
| `db-common-secrets` | `db-dbuser-password` | `DATABASE_PASSWORD` | Yes |
| `inji-verify-response-encryption` | `wrapping-key` | `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY` | No (`optional: true`) |

`inji-verify-response-encryption` holds the AES-256 wrapping key for OpenID4VP `direct_post.jwt`. The chart always passes it to the pods through a fixed `env` entry (not `extraEnvVars`, so overriding that list cannot drop it). Set `responseEncryption.wrappingKeySecret` to use another secret name. The chart only reads the secret; it never creates, changes or deletes it, so `helm upgrade` and `helm uninstall` leave the key as is.

> **The value must be base64 of exactly 32 bytes.** Create it only with the scripts in `deploy/inji-verify-service/`, or with `openssl rand -base64 32`. Without the secret, only `direct_post.jwt` is unavailable (`RESPONSE_ENCRYPTION_NOT_CONFIGURED`). With a wrong value (for example `openssl rand -hex 32`), the service fails at startup and every endpoint is down.

Create it with `deploy/inji-verify-service/create-wrapping-key.sh` and rotate it with `rotate-wrapping-key.sh`; see [deploy/inji-verify-service/README.md](../../deploy/inji-verify-service/README.md#response-encryption-wrapping-key-direct_postjwt).
