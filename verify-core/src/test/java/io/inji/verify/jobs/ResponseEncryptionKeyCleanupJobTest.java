package io.inji.verify.jobs;

import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * Only the repository is mocked; the job's own logic and its scheduling annotations are exercised for real.
 */
class ResponseEncryptionKeyCleanupJobTest {

    private AuthorizationRequestCreateResponseRepository repository;
    private ResponseEncryptionKeyCleanupJob job;

    @BeforeEach
    void setUp() {
        repository = mock(AuthorizationRequestCreateResponseRepository.class);
        job = new ResponseEncryptionKeyCleanupJob(repository);
    }

    // ---- clearExpiredKeys() ----

    @Test
    void clearsExpiredKeysUsingCurrentEpochMillis() {
        when(repository.clearExpiredPrivateKeys(anyLong())).thenReturn(3);
        long before = Instant.now().toEpochMilli();

        job.clearExpiredKeys();

        long after = Instant.now().toEpochMilli();
        ArgumentCaptor<Long> now = ArgumentCaptor.forClass(Long.class);
        verify(repository, times(1)).clearExpiredPrivateKeys(now.capture());
        assertTrue(now.getValue() >= before && now.getValue() <= after,
                "Expected the cutoff to be the current time in epoch millis");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void completesWhenNothingIsCleared() {
        when(repository.clearExpiredPrivateKeys(anyLong())).thenReturn(0);

        assertDoesNotThrow(() -> job.clearExpiredKeys());

        verify(repository, times(1)).clearExpiredPrivateKeys(anyLong());
    }

    @Test
    void propagatesRepositoryFailureSoTheTransactionRollsBack() {
        when(repository.clearExpiredPrivateKeys(anyLong())).thenThrow(new IllegalStateException("db down"));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> job.clearExpiredKeys());

        assertEquals("db down", ex.getMessage());
    }

    @Test
    void canRunRepeatedlyBecauseEachRunQueriesAgain() {
        when(repository.clearExpiredPrivateKeys(anyLong())).thenReturn(2, 0);

        job.clearExpiredKeys();
        job.clearExpiredKeys();

        verify(repository, times(2)).clearExpiredPrivateKeys(anyLong());
    }

    // ---- scheduling metadata ----

    @Test
    void isScheduledWithConfigurableCronDefaultingToEveryFiveMinutes() throws Exception {
        Scheduled scheduled = ResponseEncryptionKeyCleanupJob.class
                .getMethod("clearExpiredKeys").getAnnotation(Scheduled.class);

        assertNotNull(scheduled, "clearExpiredKeys must be @Scheduled");
        assertEquals("${inji.verify.response-encryption.key-cleanup-cron:0 */5 * * * *}", scheduled.cron());
    }

    @Test
    void runsInsideATransaction() throws Exception {
        assertNotNull(ResponseEncryptionKeyCleanupJob.class
                .getMethod("clearExpiredKeys").getAnnotation(Transactional.class));
    }
}
