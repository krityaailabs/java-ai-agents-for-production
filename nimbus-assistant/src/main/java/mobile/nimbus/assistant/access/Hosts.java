package mobile.nimbus.assistant.access;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Two hosts live in this service, and the authorization server knows each by a name of its own:
 * the self-service assistant of section 7 and the adviser's assistant of section 4. Each gets
 * the scopes it needs and no others, so each has its own tokens.
 */
@Configuration
public class Hosts {

    @Bean
    AccessTokens selfServiceTokens(@Value("${nimbus.loop.client-id}") String id,
            @Value("${nimbus.loop.client-secret}") String secret, @Value("${nimbus.loop.scope}") String scope,
            @Value("${nimbus.access.trusted-issuer}") String issuer) {
        return new AccessTokens(id, secret, scope, issuer);
    }

    @Bean
    AccessTokens adviserTokens(@Value("${nimbus.assist.client-id}") String id,
            @Value("${nimbus.assist.client-secret}") String secret, @Value("${nimbus.assist.scope}") String scope,
            @Value("${nimbus.access.trusted-issuer}") String issuer) {
        return new AccessTokens(id, secret, scope, issuer);
    }

}
