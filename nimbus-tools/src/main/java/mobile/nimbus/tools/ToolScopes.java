package mobile.nimbus.tools;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The scope that a token needs for each tool. A call without it is answered here, with 403 and
 * the name of the scope that is missing, before the server has read the body. The tool's name is
 * taken from the header Mcp-Name, which the server behind this filter compares with the body.
 */
@Component
@ConditionalOnWebApplication
@ConfigurationProperties("nimbus.tools")
public class ToolScopes extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ToolScopes.class);

    /** For each tool, the scope a caller needs. A tool that is not named here can be called by nobody. */
    private Map<String, String> scopes = Map.of();

    @Value("${nimbus.tools.resource}")
    private String resource;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication caller = SecurityContextHolder.getContext().getAuthentication();
        String tool = request.getHeader("Mcp-Name");
        if (caller == null || !caller.isAuthenticated() || !"tools/call".equals(request.getHeader("Mcp-Method"))) {
            // Not a call, by its header. If the body says otherwise, the server behind refuses the request.
            chain.doFilter(request, response);
            return;
        }
        // A call that names no tool in its header has no scope that could allow it.
        String needed = tool == null ? null : this.scopes.get(tool);
        if (needed != null && has(caller, needed)) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("REFUSED {} for {}: {}", tool == null ? "a call that names no tool" : tool, caller.getName(),
                needed == null ? "the tool has no scope" : "the token lacks " + needed);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\""
                + (needed == null ? "" : ", scope=\"" + needed + "\"") + ", resource_metadata=\""
                + this.resource.replaceFirst("(https?://[^/]+).*", "$1") + "/.well-known/oauth-protected-resource\"");
    }

    private static boolean has(Authentication caller, String scope) {
        return caller.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals("SCOPE_" + scope));
    }

    /** Every scope this server knows, for the document that describes it. */
    Set<String> all() {
        return new TreeSet<>(this.scopes.values());
    }

    public Map<String, String> getScopes() {
        return this.scopes;
    }

    public void setScopes(Map<String, String> scopes) {
        this.scopes = scopes;
    }

}
