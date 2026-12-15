# inji verify service

Helm chart for installing inji verify service.

## TL;DR

```console
$ helm repo add inji https://inji.github.io
$ helm install my-release inji/inji-verify-service
```

## Secrets

| Secret | Key | Passed to the pods as | Required |
|---|---|---|---|
| `db-common-secrets` | `db-dbuser-password` | `DATABASE_PASSWORD` | Yes |
| `inji-verify-response-encryption` | `wrapping-key` | Read-only file `/etc/inji-verify/response-encryption/wrapping-key` | Yes: pods do not start without it |

`inji-verify-response-encryption` holds the AES-256 wrapping key for OpenID4VP `direct_post.jwt`. The chart always mounts it through a fixed volume (not `extraVolumes`, so environment values cannot drop it), and the service reads the key only from that file. Set `responseEncryption.wrappingKeySecret` to use another secret name. The chart only reads the secret; it never creates, changes or deletes it, so `helm upgrade` and `helm uninstall` leave the key as is.

> **Create the secret before installing or upgrading the chart.** Never set `INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY` (in `extraEnv`, `extraEnvVars`, a configmap or Rancher): the service refuses to start while it is set. It also refuses a key that is not base64 of exactly 32 bytes, or that is published in this repository.

Create it with `deploy/inji-verify-service/create-wrapping-key.sh` and rotate it with `rotate-wrapping-key.sh`, including the upgrade order for existing environments; see [deploy/inji-verify-service/README.md](../../deploy/inji-verify-service/README.md#response-encryption-wrapping-key-direct_postjwt).
