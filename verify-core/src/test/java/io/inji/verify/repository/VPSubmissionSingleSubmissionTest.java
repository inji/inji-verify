package io.inji.verify.repository;

import io.inji.verify.models.VPSubmission;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real-database regression test: a second submission for the same request must fail on the primary key
 * and leave the first stored row unchanged (save must insert, never merge). Each save commits on its
 * own, exactly as in the service, so the test runs without a surrounding transaction.
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class VPSubmissionSingleSubmissionTest {

    @Autowired
    private VPSubmissionRepository repository;

    private static VPSubmission submission(String id, String vpToken) {
        return new VPSubmission(id, vpToken, null, null, null, "code-" + vpToken, null, false);
    }

    @Test
    void secondSubmission_isRejected_andFirstRowIsUnchanged() {
        repository.save(submission("req-1", "first"));

        assertThrows(DataIntegrityViolationException.class, () -> repository.save(submission("req-1", "second")));

        VPSubmission stored = repository.findById("req-1").orElseThrow();
        assertEquals("first", stored.getVpToken());
        assertEquals("code-first", stored.getResponseCode());
        repository.deleteById("req-1");
    }

    @Test
    void concurrentSubmissions_exactlyOneWins_andItsRowIsStored() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String token = "token-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        repository.save(submission("req-race", token));
                        return true;
                    } catch (DataIntegrityViolationException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int wins = 0;
            for (Future<Boolean> f : results) {
                if (f.get()) wins++;
            }
            assertEquals(1, wins, "exactly one concurrent submission may succeed");
        } finally {
            pool.shutdownNow();
        }

        VPSubmission stored = repository.findById("req-race").orElseThrow();
        assertEquals("code-" + stored.getVpToken(), stored.getResponseCode(), "row must be one submission's data, not a mix");
        repository.deleteById("req-race");
    }
}
