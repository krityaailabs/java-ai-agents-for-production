package mobile.nimbus.assistant.access;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Three clients live in this service, and the authorization server knows each by a name of its own:
 * the self-service assistant of section 7, the adviser's assistant of section 4, and the credit
 * desk of section 15, which is no model's host. Each gets the scopes it needs and no others, so
 * each has its own tokens.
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
    AccessTokens creditDeskTokens(@Value("${nimbus.credits.desk.client-id}") String id,
            @Value("${nimbus.credits.desk.client-secret}") String secret, @Value("${nimbus.credits.desk.scope}") String scope,
            @Value("${nimbus.access.trusted-issuer}") String issuer) {
        return new AccessTokens(id, secret, scope, issuer);
    }

    @Bean
    AccessTokens adviserTokens(@Value("${nimbus.assist.client-id}") String id,
            @Value("${nimbus.assist.client-secret}") String secret, @Value("${nimbus.assist.scope}") String scope,
            @Value("${nimbus.access.trusted-issuer}") String issuer) {
        return new AccessTokens(id, secret, scope, issuer);
    }

    /** Section 22: the credit agent, a client of its own. Until then it used the self-service assistant's token. */
    @Bean
    AccessTokens creditAgentTokens(@Value("${nimbus.credits.agent.client-id}") String id,
            @Value("${nimbus.credits.agent.client-secret}") String secret, @Value("${nimbus.credits.agent.scope}") String scope,
            @Value("${nimbus.access.trusted-issuer}") String issuer) {
        return new AccessTokens(id, secret, scope, issuer);
    }

}
