/** Clean-checkout patch verification, pause controls, GitHub App token brokering, and trusted single-PR publishing. */
@ApplicationModule(displayName = "Publisher", allowedDependencies = { "catalog", "jobs" })
@NullMarked
package cloud.dashaun.core.publisher;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
