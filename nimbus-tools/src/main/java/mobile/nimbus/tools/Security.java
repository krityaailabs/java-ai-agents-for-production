package mobile.nimbus.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may call this server: every request needs a token that our authorization server signed.
 */
// Over stdio there is no web server and no token: the server is a child of its host, and trusts its parent.
@Configuration
@ConditionalOnWebApplication
public class Security {

    @Bean
    SecurityFilterChain tokens(HttpSecurity http,
            @Value("${nimbus.tools.authorization-server}") String issuer,
            @Value("${nimbus.tools.resource}") String resource) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            // A token is checked on every request, so there is nothing to remember, and no cookie.
            .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // The protection against forged requests from a browser works with a session. No browser logs in
            // here, and with it switched on every request without a token left a session behind in memory.
            .csrf(csrf -> csrf.disable())
            .oauth2ResourceServer(server -> server
                .jwt(Customizer.withDefaults())
                // What a client reads after a 401: which server this is, and who issues tokens for it.
                .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(
                        document -> document.resource(resource).authorizationServer(issuer)
                            // The default says that tokens are tied to a client's certificate. Ours are not.
                            .tlsClientCertificateBoundAccessTokens(false))))
            .build();
    }

}
