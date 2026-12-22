package io.inji.verify.dto.dcql;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jose.shaded.gson.annotations.SerializedName;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Represents a claim query in DCQL, specifying the path to the claim and optional values for matching.")
public class ClaimQueryDto {

    @Schema(description = "Unique identifier for the claim query, used for reference in credential sets.")
    private String id;

    @NotNull(message = "DCQL_CLAIM_PATH_REQUIRED")
    @Size(min = 1, message = "DCQL_CLAIM_PATH_INVALID")
    @Schema(description = "Path to the claim within the credential. Per the DCQL spec, each element must be a non-blank string (object key), null (wildcard), or a non-negative integer (array index).")
    private List<Object> path;

    @Schema(description = "Optional list of values to match against the claim value in the credential. If provided, the claim value in the credential must match one of these values for the query to be satisfied.")
    @Size(min = 1, message = "DCQL_CLAIM_VALUES_INVALID")
    private List<Object> values;

    /**
     * ISO mdoc only (OpenID4VP 1.0 Appendix B.2.4). Always set to {@code true} by the service for
     * mso_mdoc claims and removed for every other format, whatever the caller sent. A request-side
     * signal only: never used to accept or reject a response.
     */
    @Setter
    @JsonProperty("intent_to_retain")
    @SerializedName("intent_to_retain")
    @Schema(description = "ISO mdoc only. Set to true by the service on every mso_mdoc claim; any value sent by the caller is ignored.", accessMode = Schema.AccessMode.READ_ONLY)
    private Boolean intentToRetain;

    public ClaimQueryDto(String id, List<Object> path, List<Object> values) {
        this(id, path, values, null);
    }
}
