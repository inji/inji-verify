package io.inji.verify.repository;

import io.inji.verify.models.AuthorizationRequestCreateResponse;
import org.jetbrains.annotations.NotNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AuthorizationRequestCreateResponseRepository extends JpaRepository<AuthorizationRequestCreateResponse, String> {
    List<AuthorizationRequestCreateResponse> findAllByTransactionIdOrderByExpiresAtDesc(@NotNull String transactionId);

    Optional<AuthorizationRequestCreateResponse> findByResponseEncryptionKid(@NotNull String responseEncryptionKid);

    /** Nulls the stored response-encryption private key of every expired request. {@code now} is epoch millis. */
    @Modifying
    @Query("UPDATE AuthorizationRequestCreateResponse a " +
            "SET a.responseEncryptionPrivateKey = NULL " +
            "WHERE a.expiresAt < :now AND a.responseEncryptionPrivateKey IS NOT NULL")
    int clearExpiredPrivateKeys(@Param("now") long now);
}

