package mobile.nimbus.assistant.assist;

import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.modern.client.transport.McpHttpAuthorizationErrorHandler;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import mobile.nimbus.assistant.access.AccessTokens;

import org.springframework.ai.mcp.ToolContextToMcpMetaConverter;
import org.springframework.ai.mcp.modern.client.McpModernToolFilter;
import org.springframework.ai.mcp.modern.client.McpModernToolNamePrefixGenerator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * How the adviser's assistant meets the tools server through Spring AI's MCP client: which of
 * the server's tools it offers its model, under which names, and how the server learns whose
 * bills are meant. The connection itself is three properties.
 */
@Configuration
public class ServerBillTools {

    /** The entry of a request's _meta under which the tools server reads the customer. */
    static final String CUSTOMER = "mobile.nimbus/customerId";

    /** The tools of the server that this assistant has been tried with. Others are not offered. */
    static final Set<String> OFFERED = Set.of("recentBills", "bill");

    @Bean
    McpModernToolFilter onlyTheToolsWeHaveTried() {
        return (connection, tool) -> OFFERED.contains(tool.name());
    }

    /** One server, so its tools keep their own names. With two servers a prefix tells them apart. */
    @Bean
    McpModernToolNamePrefixGenerator theServersOwnNames() {
        return McpModernToolNamePrefixGenerator.noPrefix();
    }

    /** A request of the framework's client carries the token that this host holds for the server it goes to. */
    @Bean
    McpHttpRequestCustomizer theHostsToken(@Qualifier("adviserTokens") AccessTokens tokens) {
        return McpHttpRequestCustomizer.fromSync((request, headers, context) -> {
            String token = tokens.heldFor(request.uri());
            if (token != null) {
                headers.set("Authorization", "Bearer " + token);
            }
        });
    }

    /** When the server answers 401, the host gets a token and the client asks again. After a 403 it does not. */
    @Bean
    McpHttpAuthorizationErrorHandler aTokenWhenTheServerAsksForOne(@Qualifier("adviserTokens") AccessTokens tokens) {
        return McpHttpAuthorizationErrorHandler.fromSync((request, response, context) -> tokens.after(request.uri(),
                response.statusCode(), response.headers().firstValue("WWW-Authenticate").orElse(null)));
    }

    /**
     * The customer is in the tool context, where our controller put it and no model can reach it.
     * This sends it beside the arguments of every call, under the name the tools server reads.
     */
    @Bean
    ToolContextToMcpMetaConverter theCustomerBesideTheArguments() {
        return context -> {
            Object customer = context == null ? null : context.getContext().get(BillingTools.CUSTOMER_ID);
            // With no customer nothing is sent, and the server refuses in its own words.
            return customer == null ? Map.of() : Map.of(CUSTOMER, customer);
        };
    }

}
