package io.inji.verify.dto.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jose.shaded.gson.annotations.SerializedName;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;
import java.util.Map;

@AllArgsConstructor
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ClientMetadataDto {

    @JsonProperty("vp_formats_supported")
    @SerializedName("vp_formats_supported")
    VpFormatsSupported vpFormatsSupported;

    /** direct_post.jwt only: JWK Set with the public key the Wallet encrypts the response to. */
    @JsonProperty("jwks")
    @SerializedName("jwks")
    Map<String, Object> jwks;

    /** direct_post.jwt only: content encryption ({@code enc}) values the Verifier accepts. */
    @JsonProperty("encrypted_response_enc_values_supported")
    @SerializedName("encrypted_response_enc_values_supported")
    List<String> encryptedResponseEncValuesSupported;

    public ClientMetadataDto(VpFormatsSupported vpFormatsSupported) {
        this(vpFormatsSupported, null, null);
    }
}
