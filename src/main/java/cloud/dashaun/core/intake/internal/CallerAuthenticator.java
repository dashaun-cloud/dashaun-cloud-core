package cloud.dashaun.core.intake.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import cloud.dashaun.core.intake.FactoryCaller;
import cloud.dashaun.core.intake.UnauthorizedCallerException;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

@Component
class CallerAuthenticator {

    static final String TOKEN_HEADER = "X-Factory-Token";

    private final List<ConfiguredCaller> callers;

    CallerAuthenticator(FactoryApiProperties properties) {
        List<ConfiguredCaller> entries = new ArrayList<>();
        if (properties.callers() != null) {
            for (FactoryApiProperties.CallerConfig config : properties.callers()) {
                if (config.subject() == null || config.subject().isBlank()
                        || config.token() == null || config.token().isBlank()) {
                    continue;
                }
                FactoryCaller caller = new FactoryCaller(
                        config.subject(),
                        FactoryCaller.normalizeDomains(config.domains() == null ? List.of() : config.domains()),
                        config.write());
                entries.add(new ConfiguredCaller(caller, config.token().getBytes(StandardCharsets.UTF_8)));
            }
        }
        this.callers = List.copyOf(entries);
    }

    FactoryCaller authenticate(HttpServletRequest request) {
        String token = extractToken(request);
        if (token == null || token.isBlank() || callers.isEmpty()) {
            throw new UnauthorizedCallerException("Missing or invalid factory credentials");
        }
        byte[] supplied = token.getBytes(StandardCharsets.UTF_8);
        FactoryCaller matched = null;
        for (ConfiguredCaller candidate : callers) {
            if (MessageDigest.isEqual(candidate.tokenBytes(), supplied)) {
                matched = candidate.caller();
            }
        }
        if (matched == null) {
            throw new UnauthorizedCallerException("Missing or invalid factory credentials");
        }
        return matched;
    }

    private static @Nullable String extractToken(HttpServletRequest request) {
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String bearer = auth.substring(7).trim();
            if (!bearer.isBlank()) {
                return bearer;
            }
        }
        String header = request.getHeader(TOKEN_HEADER);
        return header == null || header.isBlank() ? null : header.trim();
    }

    private record ConfiguredCaller(FactoryCaller caller, byte[] tokenBytes) {
    }
}
