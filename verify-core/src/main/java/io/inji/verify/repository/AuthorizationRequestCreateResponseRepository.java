package io.inji.verify.repository;

import io.inji.verify.models.AuthorizationRequestCreateResponse;
import org.jetbrains.annotations.NotNull;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AuthorizationRequestCreateResponseRepository extends JpaRepository<AuthorizationRequestCreateResponse, String> {
    List<AuthorizationRequestCreateResponse> findAllByTransactionIdOrderByExpiresAtDesc(@NotNull String transactionId);

    Optional<AuthorizationRequestCreateResponse> findByResponseEncryptionKid(@NotNull String responseEncryptionKid);
}

