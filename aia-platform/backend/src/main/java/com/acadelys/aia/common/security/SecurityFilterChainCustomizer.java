package com.acadelys.aia.common.security;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * Extension point for modules to contribute to the single application
 * {@code SecurityFilterChain} without circular dependencies.
 *
 * <p>The base chain (deny-by-default JWT) is built in {@link SecurityConfig};
 * every registered {@code SecurityFilterChainCustomizer} is then given the
 * mutable {@link HttpSecurity} to append its own rules — e.g. the identity
 * module's SSO/oauth2Login configuration, which must only materialize when
 * SSO is enabled.</p>
 */
@FunctionalInterface
public interface SecurityFilterChainCustomizer {

    void customize(HttpSecurity http) throws Exception;
}
