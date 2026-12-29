/** Durable Software Factory job contract, state machine, leases, and PostgreSQL persistence. */
@ApplicationModule(displayName = "Jobs", allowedDependencies = { "catalog" })
@NullMarked
package cloud.dashaun.core.jobs;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
