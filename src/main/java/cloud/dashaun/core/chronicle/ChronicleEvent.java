package cloud.dashaun.core.chronicle;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChronicleEvent(
        @NotBlank @Pattern(regexp = ID_PATTERN) String id,
        @NotNull Instant timestamp,
        @NotBlank @Size(max = 253) String domain,
        @NotBlank @Size(max = 512) String repo,
        @NotNull @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) Category category,
        @NotBlank @Size(max = 1024) String summary,
        @NotNull Visibility visibility,
        @NotBlank @Size(max = 128) String source,
        @Valid @NotNull
        @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "category", include = JsonTypeInfo.As.EXTERNAL_PROPERTY)
        @JsonSubTypes({
                @JsonSubTypes.Type(value = EventDetails.UpgradeDetails.class, name = "UPGRADE"),
                @JsonSubTypes.Type(value = EventDetails.SecurityDetails.class, name = "SECURITY"),
                @JsonSubTypes.Type(value = EventDetails.RestageDetails.class, name = "RESTAGE"),
                @JsonSubTypes.Type(value = EventDetails.FeatureDetails.class, name = "FEATURE"),
                @JsonSubTypes.Type(value = EventDetails.ChaosDetails.class, name = "CHAOS"),
                @JsonSubTypes.Type(value = EventDetails.LaunchDetails.class, name = "LAUNCH"),
                @JsonSubTypes.Type(value = EventDetails.ReleaseDetails.class, name = "RELEASE"),
                @JsonSubTypes.Type(value = EventDetails.FactoryOutcomeDetails.class, name = "FACTORY")
        }) EventDetails details) {

    public static final String ID_PATTERN =
            "(?i)(?:[0-7][0-9A-HJKMNP-TV-Z]{25}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})";

    public ChronicleEvent {
        if (category != null && details != null && !category.detailsType().isInstance(details)) {
            throw new IllegalArgumentException("Event details must match the category");
        }
    }

    public enum Category {
        UPGRADE(EventDetails.UpgradeDetails.class),
        SECURITY(EventDetails.SecurityDetails.class),
        RESTAGE(EventDetails.RestageDetails.class),
        FEATURE(EventDetails.FeatureDetails.class),
        CHAOS(EventDetails.ChaosDetails.class),
        LAUNCH(EventDetails.LaunchDetails.class),
        RELEASE(EventDetails.ReleaseDetails.class),
        FACTORY(EventDetails.FactoryOutcomeDetails.class);

        private final Class<? extends EventDetails> detailsType;

        Category(Class<? extends EventDetails> detailsType) {
            this.detailsType = detailsType;
        }

        public Class<? extends EventDetails> detailsType() {
            return detailsType;
        }
    }

    public enum Visibility {
        PUBLIC, GITHUB_AUTH
    }
}
