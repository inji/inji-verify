package io.inji.verify.dto.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nimbusds.jose.shaded.gson.annotations.SerializedName;
import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public class VpFormatsSupported {
    @JsonProperty("ldp_vc")
    @SerializedName("ldp_vc")
    private LdpVc ldpVc;

    @JsonProperty("dc+sd-jwt")
    @SerializedName("dc+sd-jwt")
    private SdJwt dcSdJwt;

    @JsonProperty("mso_mdoc")
    @SerializedName("mso_mdoc")
    private MsoMdoc msoMdoc;

    public VpFormatsSupported(LdpVc ldpVc, SdJwt dcSdJwt) {
        this(ldpVc, dcSdJwt, null);
    }
}
