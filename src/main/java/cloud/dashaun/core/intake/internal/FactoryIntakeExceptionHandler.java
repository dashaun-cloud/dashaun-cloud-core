package cloud.dashaun.core.intake.internal;

import java.util.Map;

import cloud.dashaun.core.catalog.ProjectNotAllowedException;
import cloud.dashaun.core.intake.ForbiddenProjectException;
import cloud.dashaun.core.intake.UnauthorizedCallerException;
import cloud.dashaun.core.jobs.InvalidJobTransitionException;
import cloud.dashaun.core.jobs.JobNotFoundException;
import cloud.dashaun.core.publisher.PublisherPausedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = { FactoryHttpController.class, FactoryMcpController.class, CoreDocsQueue.class })
class FactoryIntakeExceptionHandler {

    @ExceptionHandler(UnauthorizedCallerException.class)
    ResponseEntity<Map<String, String>> unauthorized(UnauthorizedCallerException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"factory\"")
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(ForbiddenProjectException.class)
    ResponseEntity<Map<String, String>> forbidden(ForbiddenProjectException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(JobNotFoundException.class)
    ResponseEntity<Map<String, String>> notFound(JobNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(PublisherPausedException.class)
    ResponseEntity<Map<String, String>> paused(PublisherPausedException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(InvalidJobTransitionException.class)
    ResponseEntity<Map<String, String>> conflict(InvalidJobTransitionException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler({ IllegalArgumentException.class, ProjectNotAllowedException.class })
    ResponseEntity<Map<String, String>> badRequest(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", ex.getMessage()));
    }
}
