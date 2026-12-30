package cloud.dashaun.core.dispatch;

import java.util.Locale;

public enum SpecialistRole {
    PLANNER,
    CODER,
    TESTER,
    REVIEWER;

    public String routingKey() {
        return "factory.specialist." + name().toLowerCase(Locale.ROOT);
    }
}
