package io.inji.verify.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.enums.ErrorCode;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

import java.io.IOException;

import static io.inji.verify.shared.Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI;
import static org.junit.jupiter.api.Assertions.*;

class DirectPostJwtSizeLimitFilterTest {

    private static final long MAX_LENGTH = 1000L;
    private static final String JWT_URI = "/v1/verify" + VP_DIRECT_POST_JWT_SUBMISSION_URI;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private DirectPostJwtSizeLimitFilter newFilter() {
        return new DirectPostJwtSizeLimitFilter(objectMapper, MAX_LENGTH, DataSize.ofBytes(MAX_LENGTH * 2));
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        return request;
    }

    // ---- constructor (startup guard) ----

    @Test
    void constructor_throws_whenTomcatLimitBelowMaxResponseLength() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new DirectPostJwtSizeLimitFilter(objectMapper, MAX_LENGTH, DataSize.ofBytes(MAX_LENGTH - 1)));

        assertTrue(ex.getMessage().contains("max-http-form-post-size"));
        assertTrue(ex.getMessage().contains("max-response-length"));
    }

    @Test
    void constructor_accepts_whenTomcatLimitEqualsMaxResponseLength() {
        assertDoesNotThrow(
                () -> new DirectPostJwtSizeLimitFilter(objectMapper, MAX_LENGTH, DataSize.ofBytes(MAX_LENGTH)));
    }

    @Test
    void constructor_accepts_whenTomcatLimitAboveMaxResponseLength() {
        assertDoesNotThrow(
                () -> new DirectPostJwtSizeLimitFilter(objectMapper, MAX_LENGTH, DataSize.ofBytes(MAX_LENGTH + 1)));
    }

    @Test
    void constructor_accepts_whenTomcatLimitIsNegativeUnlimited() {
        assertDoesNotThrow(
                () -> new DirectPostJwtSizeLimitFilter(objectMapper, MAX_LENGTH, DataSize.ofBytes(-1)));
    }

    // ---- requests the filter must ignore ----

    @Test
    void doFilter_passesThrough_forGetToJwtEndpoint_evenWhenContentLengthTooLarge() throws ServletException, IOException {
        MockHttpServletRequest request = request("GET", JWT_URI);
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_passesThrough_forPostToOtherUri_evenWhenContentLengthTooLarge() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", "/v1/verify/v2/vp-submission/direct-post");
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    // ---- requests the filter applies to ----

    @Test
    void doFilter_returns413AndStopsChain_whenContentLengthExceedsLimit() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertNull(chain.getRequest(), "chain must not run for an oversized request");
        assertTrue(response.getContentType().startsWith("application/json"));
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertEquals(ErrorCode.RESPONSE_TOO_LARGE.getErrorCode(), body.get("errorCode").asText());
        assertEquals(ErrorCode.RESPONSE_TOO_LARGE.getErrorMessage(), body.get("errorMessage").asText());
    }

    @Test
    void doFilter_passesThrough_whenContentLengthEqualsLimit() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContent(new byte[(int) MAX_LENGTH]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_passesThrough_whenContentLengthBelowLimit() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContent(new byte[(int) MAX_LENGTH - 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_passesThrough_whenContentLengthAbsent() throws ServletException, IOException {
        // Chunked uploads report -1; the filter cannot size-check them (documents a known limitation).
        MockHttpServletRequest request = request("POST", JWT_URI);
        assertEquals(-1L, request.getContentLengthLong());
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertSame(request, chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_appliesToAnyPostPathEndingWithJwtUri() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", "/anything" + VP_DIRECT_POST_JWT_SUBMISSION_URI);
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertNull(chain.getRequest());
    }
}
