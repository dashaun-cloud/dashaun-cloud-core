/** Transactional PostgreSQL outbox, broker-isolated RabbitMQ specialist dispatch, dead-lettering, replay, and direct fallback. */
@ApplicationModule(displayName = "Dispatch", allowedDependencies = { "catalog", "jobs" })
@NullMarked
package cloud.dashaun.core.dispatch;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
