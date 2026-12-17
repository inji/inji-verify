# inji verify ui

Helm chart for installing inji verify ui.

## TL;DR

```console
$ helm repo add inji https://inji.github.io/helm
$ helm install my-release inji/inji-verify-ui
```

## OpenID4VP settings

Set through `extraEnvVars` in `values.yaml` (`"true"` / `"false"`). No image rebuild is needed.

| Setting | Default | Description |
|---|---|---|
| `ENABLE_DC_API` | `false` | `true` lets same-device verification use the W3C Digital Credentials API (`response_mode=dc_api`) when no web wallet is selected. If the browser doesn't support it, the SDK falls back to `direct_post.jwt` when `ENABLE_DIRECT_POST_JWT` is `true` and the client ID is signed, otherwise to `direct_post`. |
| `ENABLE_DIRECT_POST_JWT` | `false` | `true` asks the wallet to encrypt its response (OpenID4VP 1.0 `response_mode=direct_post.jwt`) for cross-device requests, and for same-device requests that don't use the DC API (including the fallback when `ENABLE_DC_API` is `true` but the browser has no DC API support). Applies only to signed client IDs (`decentralized_identifier:` / `x509_san_dns:`); a single `pre_registered` claim still uses `direct_post`. verify-service must have response encryption configured (`inji.verify.response-encryption.wrapping-key`). Requires a verify-service version with the `direct_post.jwt` submission endpoint ([inji-verify#2531](https://github.com/inji/inji-verify/issues/2531)). Keep `false` until then. |

Both can be `true`: same-device without a web wallet uses `dc_api`; cross-device and web-wallet requests use `direct_post.jwt`. With both `false`, `direct_post` is used.
