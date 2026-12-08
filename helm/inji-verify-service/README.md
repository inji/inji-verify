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

`inji-verify-response-encryption` holds the AES-256 wrapping key (base64 of 32 bytes) for OpenID4VP `direct_post.jwt`. This chart only reads it; it never creates, changes or deletes it, so `helm upgrade` and `helm uninstall` leave the key as is. `deploy/inji-verify-service/install.sh` creates it on a fresh install. If it is missing, pods still start and only `direct_post.jwt` requests fail with `RESPONSE_ENCRYPTION_NOT_CONFIGURED`.

To create it manually, and for the rotation steps, see [deploy/inji-verify-service/README.md](../../deploy/inji-verify-service/README.md#response-encryption-wrapping-key-direct_postjwt).
