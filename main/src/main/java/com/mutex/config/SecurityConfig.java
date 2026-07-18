package com.mutex.config;

import com.mutex.auth.filter.JwtAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
                        .pathMatchers(org.springframework.http.HttpMethod.OPTIONS, "/**").permitAll()
                        // Public routes
                        .pathMatchers("/api/auth/me").authenticated()
                        .pathMatchers("/api/auth/**").permitAll()
                        .pathMatchers("/api/public/**").permitAll()
                        .pathMatchers("/api/admin/auth/login").permitAll()
                        .pathMatchers("/api/tenant-admin/public/**").permitAll()
                        .pathMatchers("/ws/**").permitAll()
                        .pathMatchers("/swagger-ui/**", "/v3/api-docs/**", "/webjars/**").permitAll()
                        .pathMatchers("/actuator/health", "/health").permitAll()
                        // Admin routes require ADMIN role
                        .pathMatchers("/api/admin/**").hasRole("ADMIN")
                        // Tenant Admin routes
                        .pathMatchers("/api/tenant-admin/**").hasRole("TENANT_ADMIN")
                        // Candidate recording routes
                        .pathMatchers("/api/recruiter/recordings/upload").authenticated()
                        .pathMatchers("/api/recruiter/recordings/upload-url").authenticated()
                        .pathMatchers("/api/recruiter/recordings/complete").authenticated()
                        // Role-specific routes
                        .pathMatchers("/api/recruiter/**").hasRole("RECRUITER")
                        .pathMatchers("/api/practice/**").hasAnyRole("PRACTICE", "CANDIDATE")
                        // Everything else requires authentication
                        .anyExchange().authenticated()
                )
                .addFilterAt(jwtAuthFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
