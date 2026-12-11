# Bundled JSON-LD Contexts

The test automation bundles these JSON-LD contexts to avoid remote context
downloads and HTTP 429 failures in shared Rancher environments.

These files are snapshots. The Inji Verify service may still fetch contexts
remotely at runtime, so changes to the remote context documents can cause
JSON-LD canonicalization or signature mismatches. Any context update should
be reviewed and the tests rerun.

<h2>Context sources</h2>

<ol>
  <li>
    <code>credentials-v1.jsonld</code>
    <ul>
      <li>Source: <a href="https://www.w3.org/2018/credentials/v1">https://www.w3.org/2018/credentials/v1</a></li>
      <li>Retrieved: 2026-11-30</li>
    </ul>
  </li>

  <li>
    <code>jws-2020-v1.jsonld</code>
    <ul>
      <li>Source: <a href="https://w3id.org/security/suites/jws-2020/v1">https://w3id.org/security/suites/jws-2020/v1</a></li>
      <li>Retrieved: 2026-11-30</li>
    </ul>
  </li>

  <li>
    <code>mosip-identity-context.jsonld</code>
    <ul>
      <li>Source: <a href="https://inji.github.io/inji-config/contexts/mosip-identity-context.json">https://inji.github.io/inji-config/contexts/mosip-identity-context.json</a></li>
      <li>Retrieved: 2026-11-30</li>
    </ul>
  </li>

  <li>
    <code>ed25519-2020-v1.jsonld</code>
    <ul>
      <li>Source: <a href="https://w3id.org/security/suites/ed25519-2020/v1">https://w3id.org/security/suites/ed25519-2020/v1</a></li>
      <li>Retrieved: 2026-12-08</li>
    </ul>
  </li>
</ol>

The bundled contexts are used by the test automation when signing and
canonicalizing JSON-LD credentials and presentations. Remote HTTP and HTTPS
context loading is disabled during test execution.