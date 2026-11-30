package dev.railguard.paymentintake;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
class DeskSecurity {
    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    UserDetailsService users(PasswordEncoder encoder) {
        String encoded = encoder.encode("RailGuardDemo!21");
        return new InMemoryUserDetailsManager(
                User.withUsername("alex").password(encoded).roles("ANALYST").build(),
                User.withUsername("morgan").password(encoded).roles("REVIEWER").build(),
                User.withUsername("casey").password(encoded).roles("ADMIN").build());
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(auth -> auth.requestMatchers("/actuator/health/**",
                        "/actuator/prometheus", "/api/csrf").permitAll().anyRequest().authenticated())
                .formLogin(form -> form.loginProcessingUrl("/api/login")
                        .successHandler((req,res,auth) -> res.setStatus(HttpServletResponse.SC_NO_CONTENT))
                        .failureHandler((req,res,e) -> res.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .logout(logout -> logout.logoutUrl("/api/logout")
                        .logoutSuccessHandler((req,res,auth) -> res.setStatus(HttpServletResponse.SC_NO_CONTENT)))
                .exceptionHandling(e -> e.authenticationEntryPoint((req,res,failure) ->
                        res.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .build();
    }
}
