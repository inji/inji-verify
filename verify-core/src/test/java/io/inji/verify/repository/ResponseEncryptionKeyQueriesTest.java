package io.inji.verify.repository;

import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.shared.Constants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The real JPQL of the two response-encryption-key queries, run through Spring Boot's
 * {@code @DataJpaTest} on the embedded in-memory database it creates for the test (nothing local or
 * production is touched; the schema is created from the entities and dropped afterwards).
 * <p>
 * {@code now} is passed in as a fixed number, so the expiry boundary does not depend on the clock.
 * Both queries are bulk updates that bypass the persistence context, so every read-back clears it
 * first (see {@link #reload}); otherwise a stale cached entity would hide the result.
 */
@DataJpaTest
class ResponseEncryptionKeyQueriesTest {

    private static final long NOW = 1_000_000L;
    private static final String WRAPPED_KEY = "wrapped-private-key";

    @Autowired
    private AuthorizationRequestCreateResponseRepository repository;

    @Autowired
    private TestEntityManager entityManager;

    // ---- helpers ----

    private static AuthorizationRequestResponseDto details(String mode) {
        return new AuthorizationRequestResponseDto("did:web:verifier.example.com", null, null, "nonce",
                "https://resp.example/post", false, false, mode, null);
    }

    /** A direct_post.jwt request; {@code privateKey} may be null for a request whose key is already cleared. */
    private void givenJwtRequest(String id, long expiresAt, String privateKey) {
        entityManager.persistAndFlush(new AuthorizationRequestCreateResponse(id, "tx-" + id,
                details(Constants.RESPONSE_MODE_DIRECT_POST_JWT), expiresAt, "kid-" + id, privateKey,
                "{\"pub\":\"" + id + "\"}"));
    }

    /** A request without response encryption: no key, no kid, no public JWK. */
    private void givenPlainRequest(String id, long expiresAt) {
        entityManager.persistAndFlush(new AuthorizationRequestCreateResponse(id, "tx-" + id,
                details(Constants.RESPONSE_MODE_DIRECT_POST), expiresAt));
    }

    /**
     * Reads the row from the database, bypassing the persistence context. Clear WITHOUT flushing: the
     * authorization details are a converter-mapped DTO without equals(), so Hibernate treats the cached
     * entity as dirty on every flush and would rewrite the whole row from its stale snapshot, undoing
     * the bulk update under test. Everything that must be written was already flushed by
     * persistAndFlush and by Hibernate's own flush before the bulk update.
     */
    private AuthorizationRequestCreateResponse reload(String id) {
        entityManager.clear();
        return repository.findById(id).orElseThrow();
    }

    private void assertKeyKept(String id) {
        assertEquals(WRAPPED_KEY, reload(id).getResponseEncryptionPrivateKey(), id + " must keep its key");
    }

    private void assertKeyCleared(String id) {
        assertNull(reload(id).getResponseEncryptionPrivateKey(), id + " must have no key");
    }

    // ---- clearExpiredPrivateKeys(now) ----

    @Test
    void expiredKey_isCleared_andTheRestOfTheRowIsUntouched() {
        givenJwtRequest("expired", NOW - 1, WRAPPED_KEY);

        assertEquals(1, repository.clearExpiredPrivateKeys(NOW));

        AuthorizationRequestCreateResponse row = reload("expired");
        assertNull(row.getResponseEncryptionPrivateKey());
        assertEquals("kid-expired", row.getResponseEncryptionKid());
        assertEquals("{\"pub\":\"expired\"}", row.getResponseEncryptionPublicJwk());
        assertEquals(NOW - 1, row.getExpiresAt());
    }

    @Test
    void liveKey_isKept() {
        givenJwtRequest("live", NOW + 1, WRAPPED_KEY);

        assertEquals(0, repository.clearExpiredPrivateKeys(NOW));

        assertKeyKept("live");
    }

    @Test
    void keyExpiringExactlyNow_isKept_becauseTheComparisonIsStrict() {
        givenJwtRequest("boundary", NOW, WRAPPED_KEY);

        assertEquals(0, repository.clearExpiredPrivateKeys(NOW));

        assertKeyKept("boundary");
    }

    @Test
    void expiredRowsWithNoKey_areIgnoredAndNotCounted() {
        givenPlainRequest("plain-expired", NOW - 1);
        givenJwtRequest("already-cleared", NOW - 1, null);

        assertEquals(0, repository.clearExpiredPrivateKeys(NOW));

        AuthorizationRequestCreateResponse plain = reload("plain-expired");
        assertNull(plain.getResponseEncryptionPrivateKey());
        assertNull(plain.getResponseEncryptionKid());
        AuthorizationRequestCreateResponse cleared = reload("already-cleared");
        assertNull(cleared.getResponseEncryptionPrivateKey());
        assertEquals("kid-already-cleared", cleared.getResponseEncryptionKid());
    }

    @Test
    void mixedBatch_clearsExactlyTheExpiredKeysAndReturnsTheirCount() {
        givenJwtRequest("expired-1", NOW - 10, WRAPPED_KEY);
        givenJwtRequest("expired-2", NOW - 1, WRAPPED_KEY);
        givenJwtRequest("boundary", NOW, WRAPPED_KEY);
        givenJwtRequest("live", NOW + 10, WRAPPED_KEY);
        givenJwtRequest("already-cleared", NOW - 5, null);
        givenPlainRequest("plain-expired", NOW - 5);

        assertEquals(2, repository.clearExpiredPrivateKeys(NOW));

        assertKeyCleared("expired-1");
        assertKeyCleared("expired-2");
        assertKeyKept("boundary");
        assertKeyKept("live");
        assertKeyCleared("already-cleared");
        assertKeyCleared("plain-expired");
    }

    @Test
    void runningTheCleanupAgain_changesNothingAndCountsZero() {
        givenJwtRequest("expired", NOW - 1, WRAPPED_KEY);
        givenJwtRequest("live", NOW + 1, WRAPPED_KEY);
        assertEquals(1, repository.clearExpiredPrivateKeys(NOW));

        // each real job run is a new transaction with a fresh persistence context; without this, the
        // stale cached entity would be re-flushed (see reload) before the second bulk update
        entityManager.clear();
        assertEquals(0, repository.clearExpiredPrivateKeys(NOW));

        assertKeyCleared("expired");
        assertKeyKept("live");
    }

    // ---- clearResponseEncryptionPrivateKey(requestId) ----

    @Test
    void clearSingleKey_clearsOnlyThatRequest() {
        givenJwtRequest("target", NOW + 1, WRAPPED_KEY);
        givenJwtRequest("other", NOW + 1, WRAPPED_KEY);

        assertEquals(1, repository.clearResponseEncryptionPrivateKey("target"));

        assertKeyCleared("target");
        assertKeyKept("other");
        assertEquals("kid-target", reload("target").getResponseEncryptionKid());
    }

    @Test
    void clearSingleKey_forUnknownRequest_changesNothing() {
        givenJwtRequest("existing", NOW + 1, WRAPPED_KEY);

        assertEquals(0, repository.clearResponseEncryptionPrivateKey("no-such-request"));

        assertKeyKept("existing");
    }

    @Test
    void clearSingleKey_isIdempotent() {
        givenJwtRequest("target", NOW + 1, WRAPPED_KEY);
        assertEquals(1, repository.clearResponseEncryptionPrivateKey("target"));

        entityManager.clear(); // a second, independent call: fresh persistence context (see reload)
        assertEquals(1, repository.clearResponseEncryptionPrivateKey("target"));

        assertKeyCleared("target");
    }
}
