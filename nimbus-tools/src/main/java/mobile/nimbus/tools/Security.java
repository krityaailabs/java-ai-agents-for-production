package mobile.nimbus.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may call this server. Every request needs a token of our authorization server that was
 * issued for this server, and a call needs the scope of its tool as well.
 */
// Over stdio there is no web server and no token: the server is a child of its host, and trusts its parent.
@Configuration
@ConditionalOnWebApplication
public class Security {

    @Bean
    SecurityFilterChain tokens(HttpSecurity http, ToolScopes toolScopes,
            @Value("${nimbus.tools.authorization-server}") String issuer,
            @Value("${nimbus.tools.resource}") String resource) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .oauth2ResourceServer(server -> server
                .jwt(Customizer.withDefaults())
                // What a client reads after a 401: which server this is, and who issues tokens for it.
                .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(document -> {
                    document.resource(resource).authorizationServer(issuer)
                        // The default says that tokens are tied to a client's certificate. Ours are not.
                        .tlsClientCertificateBoundAccessTokens(false);
                    toolScopes.all().forEach(document::scope);
                })))
            .addFilterAfter(toolScopes, BearerTokenAuthenticationFilter.class)
            .build();
    }

    /**
     * Spring Boot would also put the filter in front of the whole application, where it would run
     * before any token has been read. It belongs inside the chain above and nowhere else.
     */
    @Bean
    FilterRegistrationBean<ToolScopes> onlyInsideTheChain(ToolScopes toolScopes) {
        FilterRegistrationBean<ToolScopes> registration = new FilterRegistrationBean<>(toolScopes);
        registration.setEnabled(false);
        return registration;
    }

}
