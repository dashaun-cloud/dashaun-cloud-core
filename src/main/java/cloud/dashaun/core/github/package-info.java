/** Turns signed GitHub webhook deliveries into Chronicle events. */
@ApplicationModule(displayName = "GitHub", allowedDependencies = "chronicle")
@NullMarked
package cloud.dashaun.core.github;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
