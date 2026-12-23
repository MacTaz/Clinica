package com.clinica.config;

import com.clinica.security.ApiErrorHandlers;
import com.clinica.security.SessionTimeoutFilter;
import com.clinica.service.audit.AuditService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.ConcurrentSessionControlAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.session.HttpSessionEventPublisher;

/**
 * Deny-by-default web security (docs/SECURITY_SPEC.md 4.1 and 6): server-side sessions, CSRF cookie,
 * one session per user. Every endpoint must be mapped below or it is refused.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Lets the registry forget sessions the container destroys. */
    @Bean
    HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Run by AuthSessions when MFA completes: expire the user's older session, rotate the id, register. */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(SessionRegistry registry) {
        ConcurrentSessionControlAuthenticationStrategy control = new ConcurrentSessionControlAuthenticationStrategy(registry);
        control.setMaximumSessions(1);
        control.setExceptionIfMaximumExceeded(false);
        return new CompositeSessionAuthenticationStrategy(List.of(control,
                new ChangeSessionIdAuthenticationStrategy(), new RegisterSessionAuthenticationStrategy(registry)));
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ApiErrorHandlers errors, SessionRegistry registry,
                                            AuditService audit, Clock clock,
                                            @Value("${clinica.session.absolute-timeout}") Duration absoluteTimeout)
            throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));

        http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())) // the SPA echoes the cookie value
                .sessionManagement(sm -> sm.maximumSessions(1).sessionRegistry(registry)
                        .expiredSessionStrategy(event -> errors.write(event.getResponse(), 401,
                                "Your session has expired. Please log in again.")))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .addFilterAfter(new SessionTimeoutFilter(audit, clock, absoluteTimeout), SecurityContextHolderFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                        // Sign-in steps: the session's pre-auth state is checked in AuthService, not by role.
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf", "/api/auth/mfa/setup").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/change-password",
                                "/api/auth/mfa/enable", "/api/auth/mfa/verify").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/auth/keepalive", "/api/auth/logout").authenticated()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // Until role filtering and doctor-link checks land (spec section 15, step 5) only the
                        // receptionist reaches clinic data, so nothing leaks to a doctor or an admin by accident.
                        .requestMatchers("/api/patients/**", "/api/doctors/**", "/api/appointments/**",
                                "/api/payments/**").hasRole("RECEPTIONIST")
                        .anyRequest().denyAll());
        return http.build();
    }
}
