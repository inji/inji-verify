package io.inji.verify.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.enums.ErrorCode;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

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
        request.setContextPath("/v1/verify");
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

        assertNotNull(chain.getRequest(), "chain must run");
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_passesThrough_whenContentLengthBelowLimit() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContent(new byte[(int) MAX_LENGTH - 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "chain must run");
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_passesThrough_whenContentLengthAbsent() throws ServletException, IOException {
        // No Content-Length (-1) and an empty body: nothing to reject.
        MockHttpServletRequest request = request("POST", JWT_URI);
        assertEquals(-1L, request.getContentLengthLong());
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "chain must run");
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_skipsPostPathsThatOnlyEndWithJwtUri() throws ServletException, IOException {
        // shouldNotFilter matches the exact path within the application, not a suffix.
        MockHttpServletRequest request = request("POST", "/v1/verify/anything" + VP_DIRECT_POST_JWT_SUBMISSION_URI);
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
    }

    // ---- actual-byte enforcement (chunked / lying Content-Length) ----

    /** Request that reports no Content-Length, like a chunked upload. */
    private MockHttpServletRequest chunkedRequest(String uri, byte[] content) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setRequestURI(uri);
        request.setContextPath("/v1/verify");
        request.setContent(content);
        return request;
    }

    @Test
    void doFilter_returns413_whenChunkedBodyExceedsLimit() throws ServletException, IOException {
        MockHttpServletRequest request = chunkedRequest(JWT_URI, new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertNull(chain.getRequest());
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertEquals(ErrorCode.RESPONSE_TOO_LARGE.getErrorCode(), body.get("errorCode").asText());
    }

    @Test
    void doFilter_passesThrough_whenChunkedBodyEqualsLimit() throws ServletException, IOException {
        MockHttpServletRequest request = chunkedRequest(JWT_URI, new byte[(int) MAX_LENGTH]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_returns413_whenDeclaredContentLengthUnderstatesBody() throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", JWT_URI) {
            @Override
            public long getContentLengthLong() {
                return 10;
            }
        };
        request.setRequestURI(JWT_URI);
        request.setContextPath("/v1/verify");
        request.setContent(new byte[(int) MAX_LENGTH + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertNull(chain.getRequest());
    }

    // ---- body replay and form parameter handling ----

    private MockFilterChain runForm(String body, String queryString, String contentType, MockHttpServletResponse response)
            throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        if (contentType != null) {
            request.setContentType(contentType);
        }
        request.setQueryString(queryString);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockFilterChain chain = new MockFilterChain();
        newFilter().doFilter(request, response, chain);
        return chain;
    }

    @Test
    void doFilter_replaysBodyThroughInputStreamAndReader() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("response=abc", null, "application/x-www-form-urlencoded", response);

        HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
        assertEquals("response=abc", new String(forwarded.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        // each call gets a fresh stream
        assertEquals("response=abc", new BufferedReader(forwarded.getReader()).readLine());
        ServletInputStream in = forwarded.getInputStream();
        assertFalse(in.isFinished());
        assertTrue(in.isReady());
        in.readAllBytes();
        assertTrue(in.isFinished());
        assertThrows(UnsupportedOperationException.class, () -> in.setReadListener(null));
    }

    @Test
    void doFilter_parsesFormParametersFromBody() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=b%20c&d=e+f&flag&empty=",
                null, "application/x-www-form-urlencoded; charset=UTF-8", response);

        HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
        assertEquals(200, response.getStatus());
        assertEquals("b c", forwarded.getParameter("a"));
        assertArrayEquals(new String[]{"b c"}, forwarded.getParameterValues("a"));
        assertEquals("e f", forwarded.getParameter("d"));
        assertEquals("", forwarded.getParameter("flag"));
        assertEquals("", forwarded.getParameter("empty"));
        assertNull(forwarded.getParameter("missing"));
        assertNull(forwarded.getParameterValues("missing"));
        assertEquals(Set.of("a", "d", "flag", "empty"), Collections.list(forwarded.getParameterNames()).stream().collect(Collectors.toSet()));
    }

    @Test
    void doFilter_decodesUtf8PercentEscapes() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("v=%C3%A9", null, "application/x-www-form-urlencoded", response);

        assertEquals("\u00e9", ((HttpServletRequest) chain.getRequest()).getParameter("v"));
    }

    @Test
    void doFilter_mergesQueryStringParameters() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1", "q=x%21&b=0", "application/x-www-form-urlencoded", response);

        HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
        assertEquals("x!", forwarded.getParameter("q"));
        assertEquals("0", forwarded.getParameter("b"));
        assertEquals("1", forwarded.getParameter("a"));
    }

    @Test
    void doFilter_returns400_whenParameterRepeated() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1&a=2", null, "application/x-www-form-urlencoded", response);

        assertUnknownParameterRejection(response, chain);
    }

    private void assertUnknownParameterRejection(MockHttpServletResponse response, MockFilterChain chain)
            throws IOException {
        assertEquals(400, response.getStatus());
        assertNull(chain.getRequest());
        // Structural rejection, not a decoding failure: must not report INVALID_FORM_ENCODING.
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), json.get("errorCode").asText());
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorMessage(), json.get("errorMessage").asText());
    }

    @Test
    void doFilter_allowsExactlyFourDistinctParameters() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1&b=2&c=3&d=4", null, "application/x-www-form-urlencoded", response);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
    }

    @Test
    void doFilter_returns400_whenParameterRepeatedAcrossQueryAndBody() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1", "a=0", "application/x-www-form-urlencoded", response);

        assertUnknownParameterRejection(response, chain);
    }

    @Test
    void doFilter_returns400_whenMoreThanFourDistinctParameters() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1&b=2&c=3&d=4&e=5", null, "application/x-www-form-urlencoded", response);

        assertUnknownParameterRejection(response, chain);
    }

    @Test
    void doFilter_ignoresBodyForNonFormContentType() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1", "q=2", "application/json", response);

        HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
        assertNull(forwarded.getParameter("a"));
        assertEquals("2", forwarded.getParameter("q"));
    }

    @Test
    void doFilter_ignoresBodyWhenContentTypeAbsent() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1", null, null, response);

        assertNull(((HttpServletRequest) chain.getRequest()).getParameter("a"));
    }

    @Test
    void doFilter_skipsEmptyPairs() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("&&a=1&", null, "application/x-www-form-urlencoded", response);

        assertEquals(Set.of("a"), ((HttpServletRequest) chain.getRequest()).getParameterMap().keySet());
    }

    @Test
    void doFilter_honoursRequestCharacterEncoding() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContentType("application/x-www-form-urlencoded");
        request.setCharacterEncoding("ISO-8859-1");
        request.setContent("v=%E9".getBytes(StandardCharsets.US_ASCII));
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, new MockHttpServletResponse(), chain);

        HttpServletRequest forwarded = (HttpServletRequest) chain.getRequest();
        assertEquals("\u00e9", forwarded.getParameter("v"));
        // reader uses the request charset too
        assertEquals("v=%E9", new BufferedReader(forwarded.getReader()).readLine());
    }

    @Test
    void doFilter_readerDefaultsToUtf8_whenNoCharacterEncoding() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setCharacterEncoding((String) null);
        request.setContent("\u00e9".getBytes(StandardCharsets.UTF_8));
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(request, new MockHttpServletResponse(), chain);

        assertEquals("\u00e9", new BufferedReader(((HttpServletRequest) chain.getRequest()).getReader()).readLine());
    }

    @Test
    void doFilter_parameterMapIsCachedAndUnmodifiable() throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm("a=1", null, "application/x-www-form-urlencoded", response);

        Map<String, String[]> map = ((HttpServletRequest) chain.getRequest()).getParameterMap();
        assertSame(map, ((HttpServletRequest) chain.getRequest()).getParameterMap());
        assertThrows(UnsupportedOperationException.class, () -> map.put("x", new String[0]));
    }

    // ---- malformed percent-encoding -> 400 ----

    private void assertRejectedAsBadEncoding(String body, String queryString) throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = runForm(body, queryString, "application/x-www-form-urlencoded", response);

        assertEquals(400, response.getStatus());
        assertNull(chain.getRequest(), "controller must not run for malformed encoding");
        assertTrue(response.getContentType().startsWith("application/json"));
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertEquals(ErrorCode.INVALID_FORM_ENCODING.getErrorCode(), json.get("errorCode").asText());
        assertEquals(ErrorCode.INVALID_FORM_ENCODING.getErrorMessage(), json.get("errorMessage").asText());
    }

    @Test
    void doFilter_returns400_forInvalidHexEscapeInBody() throws ServletException, IOException {
        assertRejectedAsBadEncoding("error_description=%ZZ", null);
    }

    @Test
    void doFilter_returns400_forTruncatedEscapeInBody() throws ServletException, IOException {
        assertRejectedAsBadEncoding("response=abc%", null);
        assertRejectedAsBadEncoding("response=abc%4", null);
    }

    @Test
    void doFilter_returns400_forMalformedEscapeInParameterName() throws ServletException, IOException {
        assertRejectedAsBadEncoding("%G1=x", null);
    }

    @Test
    void doFilter_returns400_forMalformedEscapeInQueryString() throws ServletException, IOException {
        assertRejectedAsBadEncoding("a=1", "x=%G1");
    }

    @Test
    void doFilter_returns400_forUnsupportedCharset() throws ServletException, IOException {
        MockHttpServletRequest request = request("POST", JWT_URI);
        request.setContentType("application/x-www-form-urlencoded");
        request.setCharacterEncoding("ISO-8859-1");
        request.setContent("a=1".getBytes(StandardCharsets.US_ASCII));
        // Bogus charset the container would otherwise have rejected.
        MockHttpServletRequest bogus = new MockHttpServletRequest("POST", JWT_URI) {
            @Override
            public String getCharacterEncoding() {
                return "not-a-charset";
            }
        };
        bogus.setRequestURI(JWT_URI);
        bogus.setContextPath("/v1/verify");
        bogus.setContentType("application/x-www-form-urlencoded");
        bogus.setContent("a=1".getBytes(StandardCharsets.US_ASCII));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        newFilter().doFilter(bogus, response, chain);

        assertEquals(400, response.getStatus());
        assertNull(chain.getRequest());
    }
}
