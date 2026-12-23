package com.routewise.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Passwordless entry for a local demo: the app opens straight into the company account.
 *
 * <p><b>Off by default.</b> Anyone who can reach the API gets a company session when it
 * is on, so it is only switched on in the local docker setup ({@code DEMO_LOGIN=true}).
 *
 * @param enabled whether {@code POST /auth/demo} issues tokens
 * @param email   the company account the demo signs into
 */
@ConfigurationProperties(prefix = "routewise.auth.demo-login")
public record DemoLoginProperties(Boolean enabled, String email) {

    public DemoLoginProperties {
        enabled = enabled != null && enabled;
        email = email == null || email.isBlank() ? "firma@routewise.local" : email;
    }
}
