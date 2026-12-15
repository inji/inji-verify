package io.inji.verify.models;

import java.sql.Timestamp;

import io.inji.verify.dto.submission.PresentationSubmissionDto;
import io.inji.verify.serialization.impl.PresentationSubmissionDtoConverter;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jose.shaded.gson.annotations.SerializedName;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.data.domain.Persistable;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Table(name = "vp_submission")
@Getter
@Entity
@AllArgsConstructor
@NoArgsConstructor(force = true)
public class VPSubmission implements Persistable<String> {
    @Id
    @JsonProperty("state")
    @SerializedName("state")
    private final String requestId;

    @JdbcTypeCode(SqlTypes.CLOB)
    private final String vpToken;

    @Convert(converter = PresentationSubmissionDtoConverter.class)
    @Lob
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    private final PresentationSubmissionDto presentationSubmission;

    private final String error;

    private final String errorDescription;

    private final String responseCode;

    private final Timestamp responseCodeExpiryAt;

    private final boolean responseCodeUsed;

    /**
     * False until the entity is loaded from or written to the database. Makes Spring Data call
     * {@code persist} (insert-only) instead of {@code merge} for a fresh submission, so a second
     * submission for the same request fails on the primary key instead of overwriting the first row.
     * Initialised final field: not part of the generated all-args constructor.
     */
    @Transient
    @JsonIgnore
    @Getter(AccessLevel.NONE)
    private final AtomicBoolean persisted = new AtomicBoolean(false);

    @Override
    @JsonIgnore
    public String getId() {
        return requestId;
    }

    @Override
    @JsonIgnore
    public boolean isNew() {
        return !persisted.get();
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        persisted.set(true);
    }
}
