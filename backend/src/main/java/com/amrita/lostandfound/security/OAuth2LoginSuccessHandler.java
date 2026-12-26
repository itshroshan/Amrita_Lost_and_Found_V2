package com.amrita.lostandfound.security;

import com.amrita.lostandfound.model.User;
import com.amrita.lostandfound.repository.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;

@Component
public class OAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Value("${app.cookie.secure:true}")
    private boolean cookieSecure;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {

        String email = null;
        String name = null;

        // Extract email and name from the Microsoft OAuth2 principal
        Object principal = authentication.getPrincipal();
        if (principal instanceof OidcUser oidcUser) {
            email = oidcUser.getEmail();
            name = oidcUser.getFullName();
            if (name == null || name.isBlank()) {
                name = oidcUser.getPreferredUsername();
            }
        } else if (principal instanceof OAuth2User oauth2User) {
            email = oauth2User.getAttribute("preferred_username");
            name = oauth2User.getAttribute("name");
        }

        if (email == null) {
            response.sendRedirect("/login?error=no_email");
            return;
        }

        // Determine role: admin email gets admin role, others based on email domain
        Optional<User> existingUser = userRepository.findByEmail(email);
        User user;

        if (existingUser.isPresent()) {
            // Existing user — just log them in
            user = existingUser.get();
        } else {
            // New user — auto-register them based on their Amrita email
            user = new User();
            user.setEmail(email);
            user.setName(name != null ? name : email);
            user.setPassword(""); // No password for OAuth2 users
            user.setIsVerified(1);

            if (email.endsWith("@bl.students.amrita.edu")) {
                user.setRole("student");
            } else if (email.endsWith("@blr.amrita.edu")) {
                user.setRole("faculty");
            } else {
                // Unknown domain — deny access
                response.sendRedirect("/login?error=invalid_domain");
                return;
            }

            userRepository.save(user);
        }

        // Generate JWT and set it as an HttpOnly cookie (same as local login)
        String token = jwtTokenProvider.generateToken(user.getEmail(), user.getRole());

        ResponseCookie cookie = ResponseCookie.from("jwt", token)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/")
                .maxAge(24 * 60 * 60) // 1 day
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());

        // Clear the temporary OAuth2 session so subsequent API calls remain stateless (JWT-only)
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        ResponseCookie clearSession = ResponseCookie.from("JSESSIONID", "")
                .httpOnly(true)
                .secure(cookieSecure)
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, clearSession.toString());

        // Redirect to dashboard based on role
        if ("admin".equals(user.getRole())) {
            response.sendRedirect("/admin");
        } else {
            response.sendRedirect("/dashboard");
        }
    }
}
