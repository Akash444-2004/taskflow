package com.taskflow.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProxyPropertiesTest {

    @Test
    void requiresASecretWhenProductionProxyAuthenticationIsEnabled() {
        assertThatThrownBy(() -> new ProxyProperties("", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PROXY_SHARED_SECRET");
    }
}
