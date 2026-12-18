package cloud.dashaun.core.chronicle.internal;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEventIngested;
import cloud.dashaun.core.chronicle.EventIngestion;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ChronicleIngestion implements EventIngestion {

    private final ChronicleStore store;
    private final ApplicationEventPublisher publisher;

    ChronicleIngestion(ChronicleStore store, ApplicationEventPublisher publisher) {
        this.store = store;
        this.publisher = publisher;
    }

    @Override
    @Transactional
    public boolean ingest(ChronicleEvent event) {
        if (!store.insert(event)) {
            return false;
        }
        publisher.publishEvent(new ChronicleEventIngested(event));
        return true;
    }
}
