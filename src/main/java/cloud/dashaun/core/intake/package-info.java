/** Authenticated HTTP and MCP intake, per-project authorization, diff and evidence views, and no-op repeat handling. */
@ApplicationModule(displayName = "Intake", allowedDependencies = { "catalog", "jobs", "publisher", "delivery", "scheduler", "dispatch" })
@NullMarked
package cloud.dashaun.core.intake;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
