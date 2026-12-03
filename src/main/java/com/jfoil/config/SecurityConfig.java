package com.jfoil.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jfoil.security.CustomUserDetailsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(CustomUserDetailsService userDetailsService,
                                                          PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        provider.setHideUserNotFoundExceptions(false);
        return provider;
    }

    private String extractBasicUsername(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Basic ")) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(authHeader.substring(6).trim());
            String credentials = new String(decoded, StandardCharsets.UTF_8);
            int sep = credentials.indexOf(':');
            return sep >= 0 ? credentials.substring(0, sep) : credentials;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Bean
    public AuthenticationEntryPoint tinfoilAuthenticationEntryPoint() {
        return (request, response, authException) -> {
            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
            String uri = request.getRequestURI();
            boolean isFileDownload = uri != null && uri.startsWith("/tinfoil/files/");

            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);

            if (authHeader == null || !authHeader.startsWith("Basic ")) {
                response.setStatus(HttpStatus.UNAUTHORIZED.value());
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"J-Foil\"");
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("status", 401);
                body.put("error", "Thieu thong tin dang nhap. Vui long nhap Username va Password.");
                response.getWriter().write(objectMapper.writeValueAsString(body));
                return;
            }

            String username = extractBasicUsername(authHeader);
            String message;
            if (authException instanceof LockedException || authException.getCause() instanceof LockedException) {
                message = "IP tam thoi bi khoa 15 phut do nhap sai qua 5 lan. Vui long thu lai sau.";
            } else if (authException instanceof UsernameNotFoundException) {
                if (username == null || username.isEmpty()) {
                    message = "Username dang bi de trong. Vui long nhap Username.";
                } else if (!username.equals(username.trim())) {
                    message = "Tai khoan '" + username + "' khong ton tai (phat hien dau cach o dau hoac cuoi Username).";
                } else {
                    message = "Tai khoan '" + username + "' khong ton tai tren he thong. Vui long kiem tra lai Username.";
                }
            } else if (authException instanceof BadCredentialsException) {
                if (username != null && !username.isEmpty()) {
                    message = "Sai mat khau cho tai khoan '" + username + "'. Vui long kiem tra lai Password.";
                } else {
                    message = "Thong tin dang nhap khong hop le. Vui long kiem tra lai Username va Password.";
                }
            } else {
                message = "Dang nhap that bai. Vui long kiem tra lai Username va Password.";
            }

            Map<String, Object> body = new LinkedHashMap<>();
            if (isFileDownload) {
                response.setStatus(HttpStatus.UNAUTHORIZED.value());
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"J-Foil\"");
                body.put("status", 401);
                body.put("error", message);
            } else {
                // Return 200 with Tinfoil/Cyberfoil JSON "error" field so Switch displays the exact reason
                response.setStatus(HttpStatus.OK.value());
                body.put("error", message);
                body.put("directories", Collections.emptyList());
                body.put("files", Collections.emptyList());
            }
            response.getWriter().write(objectMapper.writeValueAsString(body));
        };
    }

    @Bean
    @Order(1)
    public SecurityFilterChain tinfoilFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/tinfoil/**")
            .authorizeHttpRequests(auth -> auth
                .anyRequest().hasAnyRole("USER", "ADMIN")
            )
            .httpBasic(basic -> basic
                .authenticationEntryPoint(tinfoilAuthenticationEntryPoint())
            )
            .csrf(AbstractHttpConfigurer::disable);

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain adminFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/css/**", "/js/**", "/login", "/error").permitAll()
                .requestMatchers("/admin/**", "/").hasRole("ADMIN")
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .defaultSuccessUrl("/admin", true)
                .failureHandler((request, response, exception) -> {
                    String errorType = "credentials";
                    if (exception instanceof LockedException || exception.getCause() instanceof LockedException) {
                        errorType = "locked";
                    } else if (exception instanceof DisabledException) {
                        errorType = "disabled";
                    }
                    response.sendRedirect("/login?error=" + errorType);
                })
                .permitAll()
            )
            .exceptionHandling(ex -> ex
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    response.sendRedirect("/login?error=forbidden");
                })
            )
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .permitAll()
            );

        return http.build();
    }
}
