package cloud.dashaun.core.dispatch;

import cloud.dashaun.core.jobs.FactoryJob;
import java.util.List;

public interface RoutedSpecialist {
    boolean supports(FactoryJob job, DispatchMessage message);
    void execute(FactoryJob job, DispatchMessage message);

    static void dispatch(List<RoutedSpecialist> handlers, SpecialistExecutor fallback,
            FactoryJob job, DispatchMessage message, int attempt) {
        var matches = handlers.stream().filter(h -> h.supports(job, message)).toList();
        if (matches.isEmpty()) fallback.execute(message, attempt);
        else if (matches.size() == 1) matches.getFirst().execute(job, message);
        else throw new IllegalStateException("Ambiguous specialist route");
    }
}
