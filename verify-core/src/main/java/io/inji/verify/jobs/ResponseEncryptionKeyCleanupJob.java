package io.inji.verify.jobs;

import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Periodically wipes the stored response-encryption private keys of expired authorization requests,
 * so keys that were never consumed by a wallet submission do not linger in the database.
 * The update is idempotent, so concurrent runs on multiple replicas are harmless.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ResponseEncryptionKeyCleanupJob {

    private final AuthorizationRequestCreateResponseRepository repository;

    @Scheduled(cron = "${inji.verify.response-encryption.key-cleanup-cron:0 */5 * * * *}")
    @Transactional
    public void clearExpiredKeys() {
        int cleared = repository.clearExpiredPrivateKeys(Instant.now().toEpochMilli()); // expires_at is epoch millis
        if (cleared > 0) {
            log.info("Cleared {} expired response-encryption private keys", cleared);
        }
    }
}
