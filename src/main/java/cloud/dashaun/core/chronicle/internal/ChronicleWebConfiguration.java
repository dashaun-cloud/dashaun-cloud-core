package cloud.dashaun.core.chronicle.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Configuration(proxyBeanMethods = false)
class ChronicleWebConfiguration implements WebMvcConfigurer {

    private final byte[] apiKey;

    ChronicleWebConfiguration(@Value("${chronicle.api-key}") String apiKey) {
        this.apiKey = apiKey.isBlank() ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if ("POST".equals(request.getMethod())) {
                    String supplied = request.getHeader("X-Chronicle-Key");
                    if (apiKey.length == 0 || supplied == null
                            || !MessageDigest.isEqual(apiKey, supplied.getBytes(StandardCharsets.UTF_8))) {
                        throw new ResponseStatusException(UNAUTHORIZED);
                    }
                }
                return true;
            }
        }).addPathPatterns("/api/v1/events");
    }
}
