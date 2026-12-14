package com.pokergame.web;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.preauth.AbstractPreAuthenticatedProcessingFilter;
import org.springframework.security.web.context.request.async.WebAsyncManagerIntegrationFilter;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

/**
 * Stateless token security: create, join, the WebSocket handshake and {@code /actuator/health} are open; every other
 * route needs a valid token. Filters run in this order: payload size, REST rate limit, then the token.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final PayloadSizeFilter payloadSizeFilter;
    private final EndpointRateLimitFilter endpointRateLimitFilter;
    private final ObjectMapper objectMapper;
    private final List<String> allowedOrigins;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, PayloadSizeFilter payloadSizeFilter,
            EndpointRateLimitFilter endpointRateLimitFilter, ObjectMapper objectMapper,
            @Value("${app.security.cors.allowed-origins}") List<String> allowedOrigins) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.payloadSizeFilter = payloadSizeFilter;
        this.endpointRateLimitFilter = endpointRateLimitFilter;
        this.objectMapper = objectMapper;
        this.allowedOrigins = allowedOrigins;
    }

    /** Hashes room passwords and checks them in constant time. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Builds the security filter chain.
     *
     * @throws Exception if Spring Security cannot build it
     */
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) -> ProblemResponses.writeProblem(
                                response, objectMapper, HttpStatus.UNAUTHORIZED, "Session expired or invalid token")))
                .authorizeHttpRequests(auth -> auth
                        // The Docker health check must be public so the container can report healthy.
                        .requestMatchers("/actuator/health").permitAll()
                        // Where tokens are issued.
                        .requestMatchers("/api/room/create", "/api/room/join").permitAll()
                        // STOMP authenticates on CONNECT.
                        .requestMatchers("/ws/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                // Oversized payloads first, before anything reads the body or spends a token.
                .addFilterBefore(payloadSizeFilter, DisableEncodeUrlFilter.class)
                .addFilterBefore(endpointRateLimitFilter, WebAsyncManagerIntegrationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, AbstractPreAuthenticatedProcessingFilter.class);
        return http.build();
    }

    /** Allows the configured frontend origins to call every route with GET, POST and OPTIONS. */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setExposedHeaders(List.of("Authorization"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
