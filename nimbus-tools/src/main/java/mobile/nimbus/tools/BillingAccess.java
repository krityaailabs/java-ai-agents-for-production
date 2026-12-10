package mobile.nimbus.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;

/**
 * This server's own token for billing. Billing writes a credit only for a caller whose token was
 * issued for billing and holds the scope for writing, and this server is the only such caller. The
 * token is asked for in this server's name, with the client credentials of the registration
 * "billing", and kept until it runs out. Requests that do not ask for it carry no token.
 */
@Configuration
public class BillingAccess {

    /** The name of the registration, which a request names when it needs the token. */
    static final String REGISTRATION = "billing";

    @Bean
    OAuth2AuthorizedClientManager billingTokens(ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clients, @Value("${nimbus.billing.resource}") String billing) {
        var tokenRequests = new RestClientClientCredentialsTokenResponseClient();
        // Which server the token is for. Our authorization server writes it into the token as the audience,
        // and billing refuses a token that was issued for anybody else.
        tokenRequests.setParametersCustomizer(parameters -> parameters.add("resource", billing));
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials(grant -> grant.accessTokenResponseClient(tokenRequests))
            .build());
        return manager;
    }

    @Bean
    RestClientCustomizer tokenForBilling(OAuth2AuthorizedClientManager billingTokens, OAuth2AuthorizedClientService clients) {
        var interceptor = new OAuth2ClientHttpRequestInterceptor(billingTokens);
        // A token that billing refuses with 401 or 403 is forgotten, so the next request asks for a new one.
        // Without this line the refused token is kept until it runs out.
        interceptor.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(clients));
        // The token is this server's, whoever called the tool: it is kept under one name, not one per caller.
        Authentication server = UsernamePasswordAuthenticationToken.unauthenticated("tools-server", null);
        interceptor.setPrincipalResolver(request -> server);
        return builder -> builder.requestInterceptor(interceptor);
    }

}
