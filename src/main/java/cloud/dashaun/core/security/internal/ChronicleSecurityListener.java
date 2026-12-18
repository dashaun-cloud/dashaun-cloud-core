package cloud.dashaun.core.security.internal;

import cloud.dashaun.core.chronicle.ChronicleEventIngested;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
class ChronicleSecurityListener {

    private static final Logger log = LoggerFactory.getLogger(ChronicleSecurityListener.class);

    @ApplicationModuleListener
    public void on(ChronicleEventIngested publication) {
        log.info("Security module received Chronicle event {}", publication.event().id());
    }
}
