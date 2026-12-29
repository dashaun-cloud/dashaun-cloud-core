/** SHA-bound PR verification, serialized merges, existing GitHub Actions deployment tracking, smoke checks, and recovery. */
@ApplicationModule(displayName = "Delivery", allowedDependencies = { "catalog", "jobs", "publisher" })
@NullMarked
package cloud.dashaun.core.delivery;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
