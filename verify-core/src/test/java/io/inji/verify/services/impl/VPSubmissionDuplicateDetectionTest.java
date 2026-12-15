package io.inji.verify.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.shaded.gson.Gson;
import io.inji.verify.exception.VPAlreadySubmittedException;
import io.inji.verify.services.DirectPostJwtKeyService;
import io.inji.verify.models.VPSubmission;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.repository.VPSubmissionRepository;
import io.inji.verify.services.VCSubmissionService;
import io.inji.verify.utils.JweResponseDecrypter;
import io.inji.verify.validator.DcqlValidator;
import io.mosip.pixelpass.PixelPass;
import io.mosip.vercred.vcverifier.CredentialsVerifier;
import io.mosip.vercred.vcverifier.PresentationVerifier;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Service-level test against a real database whose primary key has a Hibernate-generated name
 * (ddl-auto=create-drop): duplicate detection must not depend on constraint names. Each save commits
 * on its own, as in the service.
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class VPSubmissionDuplicateDetectionTest {

    @Autowired
    private VPSubmissionRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private VerifiablePresentationSubmissionServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new VerifiablePresentationSubmissionServiceImpl(repository, mock(CredentialsVerifier.class),
                mock(PresentationVerifier.class), mock(VerifiablePresentationRequestServiceImpl.class),
                mock(VCVerificationServiceImpl.class), mock(PixelPass.class),
                mock(AuthorizationRequestCreateResponseRepository.class), mock(Gson.class), mock(Validator.class),
                new ObjectMapper(), new DcqlValidator(), mock(VCSubmissionService.class),
                mock(JweResponseDecrypter.class), mock(DirectPostJwtKeyService.class));
    }

    private void submit(String state, String responseCode) {
        service.submitVpToken(null, "token-" + responseCode, state, null, null, responseCode, null);
    }

    @Test
    void secondSubmissionForSameRequest_isReportedAsAlreadySubmitted() {
        submit("dup-1", "code-a");
        try {
            assertThrows(VPAlreadySubmittedException.class, () -> submit("dup-1", "code-b"));
            assertEquals("token-code-a", repository.findById("dup-1").orElseThrow().getVpToken());
        } finally {
            repository.deleteById("dup-1");
        }
    }

    @Test
    void responseCodeClashOnAnotherRequest_isNotReportedAsAlreadySubmitted() {
        // The entity does not declare this constraint (it only exists in the SQL DDL), so add it here.
        jdbcTemplate.execute("ALTER TABLE vp_submission ADD CONSTRAINT uq_vp_submission_response_code UNIQUE (response_code)");
        submit("code-1", "shared");
        try {
            assertThrows(DataIntegrityViolationException.class, () -> submit("code-2", "shared"));
            assertFalse(repository.existsById("code-2"));
        } finally {
            repository.deleteById("code-1");
            jdbcTemplate.execute("ALTER TABLE vp_submission DROP CONSTRAINT uq_vp_submission_response_code");
        }
    }

    @Test
    void concurrentSubmissions_exactlyOneWins_everyLoserIsAlreadySubmitted() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Throwable>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String code = "race-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        submit("dup-race", code);
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            start.countDown();
            int wins = 0;
            for (Future<Throwable> f : results) {
                Throwable t = f.get();
                if (t == null) wins++;
                else assertInstanceOf(VPAlreadySubmittedException.class, t);
            }
            assertEquals(1, wins);
        } finally {
            pool.shutdownNow();
            repository.deleteById("dup-race");
        }
    }
}
