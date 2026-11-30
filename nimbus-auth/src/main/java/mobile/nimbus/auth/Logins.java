package mobile.nimbus.auth;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * From section 15 people log in here too: the advisers who decide on credits. A program asks for
 * a code, the adviser logs in on this server's own page and types the code in, and the program
 * then gets a token in the adviser's name (the device authorization grant, RFC 8628). The adviser's
 * password is typed into this server and nowhere else.
 */
@Configuration
@EnableConfigurationProperties(Logins.Advisers.class)
public class Logins {

    /**
     * The people this server knows. They are test users for a laptop, like the secrets of the
     * clients: a company's server asks its directory instead.
     */
    @ConfigurationProperties("nimbus.auth")
    public record Advisers(List<Adviser> localAdvisers) {

        public Advisers {
            localAdvisers = localAdvisers == null ? List.of() : List.copyOf(localAdvisers);
        }

    }

    /** One local adviser: the login, which becomes the name in every token, and the password. */
    public record Adviser(String login, String password) {
    }

    /**
     * The endpoints of the authorization server, as Spring Boot sets them up, plus the two of the
     * device authorization grant, which are off unless they are asked for.
     */
    @Bean
    @Order(1)
    SecurityFilterChain authorizationServer(HttpSecurity http) throws Exception {
        MediaTypeRequestMatcher browser = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        browser.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        return http
            .oauth2AuthorizationServer(server -> {
                http.securityMatcher(server.getEndpointsMatcher());
                server.oidc(Customizer.withDefaults())
                    // The address the screen tells the adviser to open: this server's page with a field for the code.
                    .deviceAuthorizationEndpoint(device -> device.verificationUri("/activate"))
                    .deviceVerificationEndpoint(Customizer.withDefaults());
            })
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
            // A browser that is not logged in is sent to the login page, and comes back afterwards.
            .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint("/login"), browser))
            .build();
    }

    /** Everything else: the login page, the page where the code is typed in, and the page that says it worked. */
    @Bean
    @Order(2)
    SecurityFilterChain people(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .formLogin(Customizer.withDefaults())
            .build();
    }

    @Bean
    UserDetailsService advisers(Advisers advisers) {
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        // The user store keeps only hashes. The plain passwords stay in the configuration, which is why
        // they are laptop values that an environment variable replaces.
        return new InMemoryUserDetailsManager(advisers.localAdvisers()
            .stream()
            .map(one -> User.withUsername(one.login()).password(encoder.encode(one.password())).roles("ADVISER").build())
            .toList());
    }

    /**
     * A yes to the screen is never remembered, so the page that shows the code asks at every login.
     * The store that the server has by default keeps a yes, and from the second login on the adviser
     * would no longer be shown the code to compare.
     */
    @Bean
    OAuth2AuthorizationConsentService askEveryTime() {
        return new OAuth2AuthorizationConsentService() {

            @Override
            public void save(OAuth2AuthorizationConsent consent) {
            }

            @Override
            public void remove(OAuth2AuthorizationConsent consent) {
            }

            @Override
            public OAuth2AuthorizationConsent findById(String registeredClientId, String principalName) {
                return null;
            }

        };
    }

    /**
     * The page the screen sends the adviser to. Without a code it is a field to type the code into;
     * with one (the second address the screen prints) it goes straight on. Either way the next page is
     * the server's own, which shows the code again and asks.
     */
    @RestController
    static class Activate {

        @GetMapping(value = "/activate", produces = MediaType.TEXT_HTML_VALUE)
        ResponseEntity<String> activate(@RequestParam(name = "user_code", required = false) String code) {
            if (code != null && !code.isBlank()) {
                return ResponseEntity.status(302)
                    .location(URI.create("/oauth2/device_verification?user_code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)))
                    .build();
            }
            return ResponseEntity.ok("""
                    <!DOCTYPE html>
                    <html><head><meta charset="utf-8"><title>Type in the code</title></head><body>
                    <h1>Type in the code from your screen</h1>
                    <form method="get" action="/oauth2/device_verification">
                    <input type="text" name="user_code" placeholder="XXXX-XXXX" autofocus required>
                    <button type="submit">Next</button>
                    </form>
                    </body></html>
                    """);
        }

    }

    /** Where the browser lands once the code was accepted. */
    @RestController
    static class Done {

        @GetMapping(value = "/", produces = MediaType.TEXT_PLAIN_VALUE)
        String done() {
            return "You are logged in, and the code was accepted. Go back to the advisers' screen.\n";
        }

    }

}
