package io.inji.verify;

import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Configuration for {@code @DataJpaTest} slices in verify-core, which has no application class of its own
 * (the real one lives in verify-service). Deliberately no component scan: only the entities and
 * repositories are loaded, never the services.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackageClasses = AuthorizationRequestCreateResponse.class)
@EnableJpaRepositories(basePackageClasses = AuthorizationRequestCreateResponseRepository.class)
public class DataJpaTestApplication {
}
