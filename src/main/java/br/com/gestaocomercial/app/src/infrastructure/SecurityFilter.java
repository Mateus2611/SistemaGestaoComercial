package br.com.gestaocomercial.app.src.infrastructure;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class SecurityFilter extends OncePerRequestFilter {

    private static final String PREFIX_JWT_TOKEN = "jwt_token=";
    private static final String PREFIX_BEARER = "Bearer ";

    @Value("${api.security.token.secret}")
    private String secret;

    private final RestTemplate restTemplate = new RestTemplate();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return HttpMethod.OPTIONS.matches(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String token = recoverToken(request);

        if (token != null && !token.isBlank()) {
            try {
                Algorithm algorithm = Algorithm.HMAC256(secret);

                DecodedJWT decodedJWT = JWT.require(algorithm)
                        .build()
                        .verify(token);

                String subject = decodedJWT.getSubject();

                if (!isUsuarioAtivoNoAuthService(subject)) {
                    System.err.println("Usuário inativo no auth-service: " + subject);
                    expirarCookieSessao(response);
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }

                List<String> roles = decodedJWT.getClaim("roles").asList(String.class);
                List<SimpleGrantedAuthority> authorities = roles != null
                        ? roles.stream()
                                .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r.toUpperCase())
                                .map(SimpleGrantedAuthority::new)
                                .toList()
                        : Collections.emptyList();

                var authentication = new UsernamePasswordAuthenticationToken(subject, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);

            } catch (Exception e) {
                System.err.println("Falha na validação do JWT no Monolito: " + e.getMessage());
                expirarCookieSessao(response);
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isUsuarioAtivoNoAuthService(String email) {
        try {
            String url = "http://localhost:8081/api/auth/status?email=" + email;
            Boolean ativo = restTemplate.getForObject(url, Boolean.class);
            return Boolean.TRUE.equals(ativo);
        } catch (Exception e) {
            System.err.println("Erro ao consultar status do usuário no auth-service: " + e.getMessage());
            return true;
        }
    }

    private void expirarCookieSessao(HttpServletResponse response) {
        Cookie cookie = new Cookie("jwt_token", "");
        cookie.setPath("/");
        cookie.setMaxAge(0);
        response.addCookie(cookie);
    }

    private String recoverToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null) {
            if (authHeader.startsWith(PREFIX_JWT_TOKEN)) {
                return authHeader.substring(PREFIX_JWT_TOKEN.length()).trim();
            }
            if (authHeader.startsWith(PREFIX_BEARER)) {
                return authHeader.substring(PREFIX_BEARER.length()).trim();
            }
        }

        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if ("jwt_token".equals(cookie.getName())) {
                    return cookie.getValue().trim();
                }
            }
        }

        return null;
    }
}