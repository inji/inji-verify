package io.inji.verify.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.shared.Constants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static io.inji.verify.shared.Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI;

/**
 * Rejects oversized direct_post.jwt submissions with 413 based on the actual body bytes
 * (bounded read, not just Content-Length) before the form body is parsed.
 * <p>
 * The limit is {@code server.tomcat.max-http-form-post-size}, the same setting Tomcat uses for
 * form bodies elsewhere (so it covers all form endpoints; default 2 MB). This filter reads and
 * parses the body itself, so Tomcat's own form limit never applies to this endpoint and there is
 * nothing to compare against. A negative value (Tomcat's "unlimited") is refused at startup.
 */
@Slf4j
@Component
// Must run before any filter that reads request parameters (e.g. HiddenHttpMethodFilter at -10000,
// FormContentFilter at -9900), since that would consume the form body this filter needs to read.
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class DirectPostJwtSizeLimitFilter extends OncePerRequestFilter {

    private final long maxResponseLength;
    private final ObjectMapper objectMapper;

    public DirectPostJwtSizeLimitFilter(
            ObjectMapper objectMapper,
            @Value("${server.tomcat.max-http-form-post-size:2MB}") DataSize maxFormPostSize) {
        this.objectMapper = objectMapper;
        this.maxResponseLength = maxFormPostSize.toBytes();
        if (maxResponseLength < 0) {
            throw new IllegalStateException(
                    "server.tomcat.max-http-form-post-size must not be negative (" + maxResponseLength
                            + "); unlimited is not allowed for direct_post.jwt");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Skip every request except POSTs to the direct-post-jwt endpoint.
        return !HttpMethod.POST.matches(request.getMethod())
                || !VP_DIRECT_POST_JWT_SUBMISSION_URI.equals(
                        UrlPathHelper.defaultInstance.getPathWithinApplication(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Fast path: a declared Content-Length over the limit is rejected without reading anything.
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxResponseLength) {
            log.warn("direct_post.jwt submission rejected: Content-Length {} exceeds limit {}", contentLength, maxResponseLength);
            rejectTooLarge(response);
            return;
        }
        // Content-Length can be absent (chunked) or wrong, so enforce the limit on actual bytes,
        // reading at most limit+1 bytes before any form parsing happens.
        byte[] body = readBounded(request.getInputStream(), maxResponseLength);
        if (body == null) {
            log.warn("direct_post.jwt submission rejected: body exceeds limit {} bytes", maxResponseLength);
            rejectTooLarge(response);
            return;
        }
        CachedBodyRequest wrapped = new CachedBodyRequest(request, body);
        try {
            // Parse once up front so malformed percent-encoding fails here as a 4xx,
            // instead of surfacing later inside Spring's @RequestParam resolution as a 500.
            wrapped.getParameterMap();
        } catch (VPRequestValidationException e) {
            log.warn("direct_post.jwt submission rejected: repeated, excess or query-string parameters");
            reject(response, HttpServletResponse.SC_BAD_REQUEST, ErrorCode.UNKNOWN_PARAMETER);
            return;
        } catch (IllegalArgumentException e) {
            log.warn("direct_post.jwt submission rejected: malformed form/query encoding");
            reject(response, HttpServletResponse.SC_BAD_REQUEST, ErrorCode.INVALID_FORM_ENCODING);
            return;
        }
        chain.doFilter(wrapped, response);
    }

    /** Returns the body, or null if it is longer than {@code limit} bytes. */
    private static byte[] readBounded(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0;
        int n;
        // Never read more than the remaining budget plus one byte, so the first excess byte stops us.
        while ((n = in.read(buf, 0, (int) (Math.min(limit - total, buf.length - 1L) + 1))) != -1) {
            total += n;
            if (total > limit) {
                return null;
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private void rejectTooLarge(HttpServletResponse response) throws IOException {
        reject(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, ErrorCode.RESPONSE_TOO_LARGE);
    }

    private void reject(HttpServletResponse response, int status, ErrorCode code) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(new ErrorDto(code)));
    }

    /**
     * Replays the already-consumed body and serves form parameters from it (a query string is
     * rejected), since the container can no longer parse them from the drained stream.
     */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private static final int MAX_DISTINCT_PARAMS = Constants.DIRECT_POST_JWT_ALLOWED_PARAMS.size();

        private final byte[] body;
        private Map<String, String[]> parameters;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                @Override public int read() { return in.read(); }
                @Override public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
            };
        }

        @Override
        public BufferedReader getReader() {
            String enc = getCharacterEncoding();
            Charset cs = enc != null ? Charset.forName(enc) : StandardCharsets.UTF_8;
            return new BufferedReader(new InputStreamReader(getInputStream(), cs));
        }

        @Override
        public String getParameter(String name) {
            String[] values = getParameterMap().get(name);
            return values == null || values.length == 0 ? null : values[0];
        }

        @Override
        public String[] getParameterValues(String name) {
            return getParameterMap().get(name);
        }

        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.enumeration(getParameterMap().keySet());
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            if (parameters == null) {
                Map<String, List<String>> collected = new LinkedHashMap<>();
                Charset cs = getCharacterEncoding() != null ? Charset.forName(getCharacterEncoding()) : StandardCharsets.UTF_8;
                // direct_post.jwt fields (response, state, ...) are only accepted from the form body, so
                // an encrypted response never lands in request URLs / access logs.
                if (getQueryString() != null && !getQueryString().isEmpty()) {
                    throw new VPRequestValidationException(ErrorCode.UNKNOWN_PARAMETER,
                            "Parameters must be sent in the form body, not the query string");
                }
                String contentType = getContentType();
                if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith(MediaType.APPLICATION_FORM_URLENCODED_VALUE)) {
                    parse(new String(body, StandardCharsets.ISO_8859_1), cs, collected);
                }
                Map<String, String[]> result = new LinkedHashMap<>();
                collected.forEach((k, v) -> result.put(k, v.toArray(new String[0])));
                parameters = Collections.unmodifiableMap(result);
            }
            return parameters;
        }

        private static void parse(String raw, Charset cs, Map<String, List<String>> out) {
            if (raw == null || raw.isEmpty()) {
                return;
            }
            for (int start = 0; start < raw.length();) {
                int end = raw.indexOf('&', start);
                if (end < 0) {
                    end = raw.length();
                }
                String pair = raw.substring(start, end);
                start = end + 1;
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq);
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                String decodedKey = decode(key, cs);
                // Bound memory before the controller runs: the endpoint accepts at most
                // MAX_DISTINCT_PARAMS distinct parameters, each only once.
                if (out.containsKey(decodedKey) || out.size() >= MAX_DISTINCT_PARAMS) {
                    throw new VPRequestValidationException(
                            ErrorCode.UNKNOWN_PARAMETER, "Repeated or excess parameters");
                }
                out.computeIfAbsent(decodedKey, k -> new ArrayList<>()).add(decode(value, cs));
            }
        }

        private static String decode(String s, Charset cs) {
            // Body was read as ISO-8859-1 (1 byte per char); re-map bytes before percent-decoding.
            return URLDecoder.decode(new String(s.getBytes(StandardCharsets.ISO_8859_1), cs), cs);
        }
    }
}
