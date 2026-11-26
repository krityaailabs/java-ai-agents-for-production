package mobile.nimbus.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Who may call the gateway. A host shows a token that was issued for the gateway, and the name
 * in that token decides which tools the host sees. The name used to be in the path, where anybody
 * could write it.
 */
@Configuration
public class Security {

    @Bean
    SecurityFilterChain tokens(HttpSecurity http, @Value("${nimbus.gateway.authorization-server}") String issuer,
            @Value("${nimbus.gateway.resource}") String resource) throws Exception {
        return http.authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf -> csrf.disable())
            .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults())
                .protectedResourceMetadata(metadata -> metadata.protectedResourceMetadataCustomizer(
                        document -> document.resource(resource).authorizationServer(issuer)
                            // The default says that tokens are tied to a client's certificate. Ours are not.
                            .tlsClientCertificateBoundAccessTokens(false))))
            .build();
    }

}
