package com.rightpath.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.rightpath.filter.ApiJwtAuthenticationFilter;
import com.rightpath.service.impl.UserDetailsServiceImpl;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.web.cors.CorsConfigurationSource;

@Configuration
public class ApiSecurityConfig {
	@Bean
	public UserDetailsService userDetailsService() {
		return new UserDetailsServiceImpl();
	}

	@Bean
	public PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration)
			throws Exception {
		return authenticationConfiguration.getAuthenticationManager();
	}

	@Bean
	public AuthenticationProvider authenticationProvider() {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
		provider.setPasswordEncoder(passwordEncoder());
		provider.setUserDetailsService(userDetailsService());
		return provider;
	}
	
	
    @Bean
    @Order(1)
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, ApiJwtAuthenticationFilter apiJwtAuthenticationFilter, CorsConfigurationSource corsConfigurationSource) throws Exception {

        http.securityMatcher("/api/**")
		.cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
			// Allow browser CORS preflight through Spring Security.
			.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

			// Public by necessity: signing in and recovering an account happen before there is a token.
			// Method-pinned, and rate limited by AuthRateLimitFilter. update-password still demands a
			// verified, unexpired OTP in the service.
			.requestMatchers(HttpMethod.POST, "/api/login", "/api/register", "/api/refresh", "/api/logout",
					"/api/generate-otp", "/api/validate-otp").permitAll()
			.requestMatchers(HttpMethod.PUT, "/api/update-password").permitAll()

			// Uptime monitors and load balancers have no token. Returns only the status.
			.requestMatchers(HttpMethod.GET, "/api/health").permitAll()

			// The "confirm your slot" link in the acknowledgement mail. It is opened from a mail client, so there is
			// no login; the controller refuses any request whose signed token does not match the application.
			.requestMatchers(HttpMethod.GET, "/api/job-applications/acknowledge").permitAll()

			// The candidate's phone has no login. Each of these resolves a pairing token
			// (MobilePairingService) and refuses without one. Listed one by one so a new
			// /api/mobile endpoint is private until someone decides otherwise.
			.requestMatchers(HttpMethod.GET, "/api/mobile/pairing-status").permitAll()
			.requestMatchers(HttpMethod.POST, "/api/mobile/room-scan", "/api/mobile/proctor-capture",
					"/api/mobile/recording-upload", "/api/mobile/recording-upload/**",
					"/api/mobile/recording-event", "/api/mobile/recording-outcome").permitAll()

			// Runs code on this server: signed in AND allowed to run code, not just any valid token.
			.requestMatchers("/api/compile/**", "/api/compiler/run").hasAuthority("COMPILER_RUN")

			// Service-to-service recording resolver for StrengthOut (verified via X-RightPath-Key header in controller).
			.requestMatchers(HttpMethod.GET, "/api/integrations/strengthout/recordings/**").permitAll()

			// Public Candidate Showcase directory, profiles, intro video stream, and avatar photo (no login required).
			.requestMatchers(HttpMethod.GET, "/api/showcase/public", "/api/showcase/public/**").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(apiJwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
