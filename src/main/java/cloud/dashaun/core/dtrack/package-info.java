/** Keeps OWASP Dependency-Track project versions aligned with what is running in production. */
@ApplicationModule(displayName = "Dependency Track", allowedDependencies = { "chronicle" })
@NullMarked
package cloud.dashaun.core.dtrack;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
