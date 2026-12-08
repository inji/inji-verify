package io.inji.verify.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.enums.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static io.inji.verify.shared.Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI;

/**
 * Rejects oversized direct_post.jwt submissions with 413 based on Content-Length, before the
 * form body is read/parsed.
 * <p>
 * Tomcat silently drops form bodies larger than {@code server.tomcat.max-http-form-post-size},
 * which would surface as a misleading 400 (missing response). That setting must therefore be at
 * or above the configured limit; this is enforced at startup.
 */
@Slf4j
@Component
public class DirectPostJwtSizeLimitFilter extends OncePerRequestFilter {

    private final long maxResponseLength;
    private final ObjectMapper objectMapper;

    public DirectPostJwtSizeLimitFilter(
            ObjectMapper objectMapper,
            @Value("${inji.verify.direct-post-jwt.max-response-length:1048576}") long maxResponseLength,
            @Value("${server.tomcat.max-http-form-post-size:2MB}") DataSize tomcatMaxFormPostSize) {
        this.objectMapper = objectMapper;
        this.maxResponseLength = maxResponseLength;
        long tomcatLimit = tomcatMaxFormPostSize.toBytes();
        // A negative Tomcat limit means "unlimited", so only compare when it is enabled.
        if (tomcatLimit >= 0 && tomcatLimit < maxResponseLength) {
            throw new IllegalStateException(
                    "server.tomcat.max-http-form-post-size (" + tomcatLimit
                            + ") must be >= inji.verify.direct-post-jwt.max-response-length (" + maxResponseLength + ")");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Skip every request except POSTs to the direct-post-jwt endpoint.
        return !HttpMethod.POST.matches(request.getMethod())
                || !request.getRequestURI().endsWith(VP_DIRECT_POST_JWT_SUBMISSION_URI);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Reads the Content-Length header only; does not touch the body. -1 when absent (e.g. chunked).
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxResponseLength) {
            log.error("direct_post.jwt submission rejected: Content-Length {} exceeds limit {}", contentLength, maxResponseLength);
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE); // 413
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(new ErrorDto(ErrorCode.RESPONSE_TOO_LARGE)));
            return; // stop the chain: the form is never parsed and the controller never runs
        }
        chain.doFilter(request, response);
    }
}
