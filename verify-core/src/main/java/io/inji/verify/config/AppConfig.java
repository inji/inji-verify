package io.inji.verify.config;

import com.nimbusds.jose.shaded.gson.Gson;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.key.WrappingKeySource;
import io.mosip.pixelpass.PixelPass;
import io.mosip.vercred.vcverifier.CredentialsVerifier;
import io.mosip.vercred.vcverifier.PresentationVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import io.inji.verify.utils.JweResponseDecrypter;

@Configuration
// PrivateKeyWrapper is not imported: it is created by the privateKeyWrapper bean below.
@Import(JweResponseDecrypter.class)
public class AppConfig {
    @Bean
    public CredentialsVerifier credentialsVerifier() {
        return new CredentialsVerifier();
    }

    @Bean
    public PresentationVerifier presentationVerifier() {
        return new PresentationVerifier();
    }

    @Bean
    public PixelPass pixelPass() {
        return new PixelPass();
    }

    @Bean
    public Gson Gson() {
        return new Gson();
    }

    /**
     * Registered here rather than by component scan, so that applications that use verify-core
     * without scanning {@code io.inji.verify.key} (such as Inji Certify) still get it. The key comes
     * from the application's {@link WrappingKeySource} bean; without one, the application starts and
     * only {@code direct_post.jwt} is unavailable.
     */
    @Bean
    public PrivateKeyWrapper privateKeyWrapper(ObjectProvider<WrappingKeySource> wrappingKeySource) {
        WrappingKeySource source = wrappingKeySource.getIfAvailable();
        return new PrivateKeyWrapper(source == null ? null : source.wrappingKey());
    }
}
