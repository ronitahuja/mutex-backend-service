package com.mutex.config;

import com.mutex.auth.filter.JwtAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;

@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {
    private final JwtAuthFilter jwtAuthFilter;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(cors -> {
                })                                           // enable CORS handling
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        // Allow ALL OPTIONS preflight requests (CORS)
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // Public authentication and invitation routes
                        .pathMatchers(HttpMethod.POST,
                                "/api/admin/auth/login",
                                "/api/auth/login/tenant-admin",
                                "/api/auth/login/recruiter",
                                "/api/tenant-admin/public/onboard")
                        .permitAll()
                        .pathMatchers(HttpMethod.GET,
                                "/api/auth/candidate-invitations/{invitationToken}")
                        .permitAll()
                        .pathMatchers(HttpMethod.POST,
                                "/api/auth/candidate-invitations/{invitationToken}/otp",
                                "/api/auth/candidate-invitations/{invitationToken}/verify")
                        .permitAll()
                        .pathMatchers(
                                "/api/auth/me",
                                "/api/auth/session")
                        .authenticated()
                        // Only the intended tenant-logo read contract is public.
                        // Future /api/public routes fail closed by default.
                        .pathMatchers(
                                HttpMethod.GET,
                                "/api/public/logos/{filename}",
                                "/api/public/tenant-context")
                        .permitAll()
                        // Public contact is an exact, validated, rate-limited
                        // POST contract. Other /api/public routes stay closed.
                        .pathMatchers(
                                HttpMethod.POST,
                                "/api/public/contact")
                        .permitAll()
                        // Browser WebSockets authenticate inside their handlers
                        // because the native API cannot attach an Authorization
                        // header. Keep the handshake allowlist exact.
                        .pathMatchers(
                                HttpMethod.GET,
                                "/ws/terminal/{sessionId}",
                                "/ws/screen/{projectId}/{candidateEmail}")
                        .permitAll()
                        .pathMatchers("/actuator/health", "/health").permitAll()
                        // Admin routes require ADMIN role
                        .pathMatchers("/api/admin/**").hasRole("ADMIN")
                        .pathMatchers(
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/webjars/**")
                        .hasRole("ADMIN")
                        // Tenant Admin routes
                        .pathMatchers("/api/tenant-admin/**").hasRole("TENANT_ADMIN")
                        // Candidate recording routes
                        .pathMatchers("/api/recruiter/recordings/upload").hasRole("CANDIDATE")
                        .pathMatchers("/api/recruiter/recordings/complete").hasRole("CANDIDATE")
                        // Role-specific routes
                        .pathMatchers("/api/recruiter/**").hasRole("RECRUITER")
                        .pathMatchers("/api/candidate/**").hasRole("CANDIDATE")
                        .pathMatchers("/api/chat/**").hasRole("CANDIDATE")
                        .pathMatchers("/api/execution/**").hasRole("CANDIDATE")
                        .pathMatchers("/api/preview/**").hasRole("CANDIDATE")
                        .pathMatchers("/api/terminal/**").hasRole("RECRUITER")
                        .pathMatchers("/api/interview/chat/**")
                        .hasAnyRole("RECRUITER", "CANDIDATE")
                        // A newly introduced route must declare its authorization
                        // policy here instead of inheriting generic authenticated access.
                        .anyExchange().denyAll()
                )
                .addFilterAt(jwtAuthFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
