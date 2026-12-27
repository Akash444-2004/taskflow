package com.taskflow.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Settings for restricting production API calls to the configured reverse proxy.
 */
@ConfigurationProperties("app.proxy")
public record ProxyProperties(
        @DefaultValue("") String sharedSecret,
        @DefaultValue("false") boolean requireSharedSecret
) {

    public ProxyProperties {
        if (sharedSecret == null) {
            sharedSecret = "";
        }
        if (requireSharedSecret && !StringUtils.hasText(sharedSecret)) {
            throw new IllegalStateException(
                    "PROXY_SHARED_SECRET must be configured when proxy authentication is required."
            );
        }
    }
}
