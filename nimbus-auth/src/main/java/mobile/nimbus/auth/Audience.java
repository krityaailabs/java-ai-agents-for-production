package mobile.nimbus.auth;

import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.stereotype.Component;

/**
 * Says for which server a token is meant. A host names the server in the "resource" parameter of
 * its token request (RFC 8707), and the name goes into the token as its audience. Without this
 * class the parameter is ignored and the audience of every token is the host's own client id.
 */
@Component
@ConfigurationProperties("nimbus.auth")
public class Audience implements OAuth2TokenCustomizer<JwtEncodingContext> {

    /** For each client id, the servers that this client may ask a token for. */
    private Map<String, List<String>> resources = Map.of();

    @Override
    public void customize(JwtEncodingContext context) {
        if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
            return;
        }
        String asked = resourceIn(context.getAuthorizationGrant());
        if (asked == null) {
            // No server named: the token keeps the default audience, which no server of ours accepts.
            return;
        }
        String client = context.getRegisteredClient().getClientId();
        if (!this.resources.getOrDefault(client, List.of()).contains(asked)) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("invalid_target", "This client may not ask for a token for " + asked, null));
        }
        context.getClaims().audience(List.of(asked));
    }

    private static String resourceIn(Authentication grant) {
        if (grant instanceof OAuth2AuthorizationGrantAuthenticationToken request
                && request.getAdditionalParameters().get("resource") instanceof String resource) {
            return resource;
        }
        return null;
    }

    public Map<String, List<String>> getResources() {
        return this.resources;
    }

    public void setResources(Map<String, List<String>> resources) {
        this.resources = resources;
    }

}
