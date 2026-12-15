# inji verify service

Helm chart for installing inji verify service.

## TL;DR

```console
$ helm repo add inji https://inji.github.io
$ helm install my-release inji/inji-verify-service
```

## direct_post.jwt settings

These are set in `extraEnvVars` in `values.yaml`.

| Environment variable | Default | Description |
|---|---|---|
| `SERVER_TOMCAT_MAX_HTTP_FORM_POST_SIZE` | `2MB` | Maximum size of a form body. This is also the limit for the **whole request body** of `direct_post.jwt` submissions: larger requests get HTTP 413. It applies to all form endpoints, not only `direct_post.jwt`. Must not be negative. See [Side effects of the shared limit](#side-effects-of-the-shared-form-size-limit). |
| `INJI_VERIFY_RESPONSE_ENCRYPTION_KEY_CLEANUP_CRON` | `0 0 * * * *` | Schedule (Spring six-field cron: second, minute, hour, day of month, month, day of week) of the job that clears the stored response-encryption private keys of expired requests. Default is hourly. |

### Side effects of the shared form-size limit

- **Don't lower it below realistic `vp_token` sizes.** Above the limit, `/direct-post-jwt` returns a
  clear HTTP 413. On `/direct-post`, however, Tomcat silently drops the oversized form body, so a valid
  submission gets a misleading `400 EITHER_VP_TOKEN_OR_ERROR_REQUIRED`.
- **Raising it affects every form endpoint.** `/direct-post` also accepts larger bodies, and Tomcat
  holds each one in memory while parsing it.
- **`-1` (unlimited) stops the service at startup.** Before upgrading, check that no environment
  configuration, including the config-server repository, sets it to `-1`.
- JSON endpoints (`/dc-api`, `/vp-request`) and multipart uploads are not affected.

### Ingress and proxy body-size limits

Any ingress or proxy in front of the service must allow request bodies **at least as large** as
`SERVER_TOMCAT_MAX_HTTP_FORM_POST_SIZE`. Otherwise it rejects large submissions before they reach
the service. When raising the limit, raise these as well:

- **nginx ingress**: `client_max_body_size` (annotation `nginx.ingress.kubernetes.io/proxy-body-size`)
  defaults to **1 MB**, which is below the 2 MB default above.
- **Istio / Envoy**: any request size limit configured on the gateway or in an `EnvoyFilter` that
  the `VirtualService` in this chart routes through.
