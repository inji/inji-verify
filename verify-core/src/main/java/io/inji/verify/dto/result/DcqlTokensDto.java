package io.inji.verify.dto.result;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;

@AllArgsConstructor
@Getter
public class DcqlTokensDto {
    private Map<String, List<JSONObject>> ldpVpTokens;
    private Map<String, List<JSONObject>> ldpVcTokens;
    private Map<String, List<String>> sdJwtTokens;
    /** mso_mdoc: credential query id to base64url DeviceResponses, as received. */
    private Map<String, List<String>> mdocTokens;

    public DcqlTokensDto(Map<String, List<JSONObject>> ldpVpTokens, Map<String, List<JSONObject>> ldpVcTokens,
                         Map<String, List<String>> sdJwtTokens) {
        this(ldpVpTokens, ldpVcTokens, sdJwtTokens, Map.of());
    }
}
