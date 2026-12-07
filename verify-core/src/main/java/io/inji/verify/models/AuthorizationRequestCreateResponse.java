package io.inji.verify.models;

import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.serialization.impl.AuthorizationRequestResponseDtoConverter;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;

import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@AllArgsConstructor
@NoArgsConstructor(force = true)
@Table(name = "authorization_request_details")
@ToString
public class AuthorizationRequestCreateResponse implements Serializable {
    @Id
    private final String requestId;

    @NotNull
    private final String transactionId;

    @NotNull
    @Convert(converter = AuthorizationRequestResponseDtoConverter.class)
    @Lob
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    private final AuthorizationRequestResponseDto authorizationDetails;

    @NotNull
    private final long expiresAt;

    // The three encryption key columns are set only for response_mode=direct_post.jwt.

    /** Key ID of the response encryption key; the Wallet echoes it in the JWE header. */
    @Column(name = "response_encryption_kid", length = 64)
    private final String responseEncryptionKid;

    /** Private JWK, encrypted with the wrapping key. Cleared once it is no longer needed. */
    @Setter
    @ToString.Exclude
    @Lob
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "response_encryption_private_key")
    private String responseEncryptionPrivateKey;

    /** Public JWK exactly as sent to the Wallet in client_metadata.jwks. */
    @Lob
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "response_encryption_public_jwk")
    private final String responseEncryptionPublicJwk;

    /** For requests without response encryption (direct_post, dc_api). */
    public AuthorizationRequestCreateResponse(String requestId, String transactionId,
                                              AuthorizationRequestResponseDto authorizationDetails, long expiresAt) {
        this(requestId, transactionId, authorizationDetails, expiresAt, null, null, null);
    }
}
