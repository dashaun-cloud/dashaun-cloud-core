/** Continuous prioritized review, vulnerability patching, bounded scheduling, quarantine, and cost/intervention telemetry. */
@ApplicationModule(displayName = "Scheduler", allowedDependencies = { "catalog", "jobs", "publisher", "delivery", "dispatch", "reconcile" })
@NullMarked
package cloud.dashaun.core.scheduler;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
