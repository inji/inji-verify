package io.inji.verify.config;

import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.key.WrappingKeySource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AppConfigTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void should_startUnconfigured_when_wrappingKeySourceIsAbsent() {
        // As in Inji Certify, which uses verify-core without supplying a key.
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();

        PrivateKeyWrapper wrapper = new AppConfig().privateKeyWrapper(beanFactory.getBeanProvider(WrappingKeySource.class));

        assertFalse(wrapper.isConfigured());
    }

    @Test
    void should_startUnconfigured_when_wrappingKeySourceSuppliesNoKey() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory(
                Map.of("wrappingKeySource", (WrappingKeySource) () -> null));

        PrivateKeyWrapper wrapper = new AppConfig().privateKeyWrapper(beanFactory.getBeanProvider(WrappingKeySource.class));

        assertFalse(wrapper.isConfigured());
    }

    @Test
    void should_useSuppliedKey_when_wrappingKeySourceSuppliesKey() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory(
                Map.of("wrappingKeySource", (WrappingKeySource) () -> KEY));

        PrivateKeyWrapper wrapper = new AppConfig().privateKeyWrapper(beanFactory.getBeanProvider(WrappingKeySource.class));

        assertTrue(wrapper.isConfigured());
    }
}
