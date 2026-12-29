package cloud.dashaun.core.publisher;

public interface GitHubAppTokenBroker {

    ScopedInstallationToken mintRepositoryToken(String repository, TokenScope scope);

    void revokeToken(String token);
}
