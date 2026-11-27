package mobile.nimbus.assistant.credit;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the credit agent is given: its tools, by name, each with the pin of section 13, and what
 * one request may use at most.
 *
 * @param offeredTools the tools of the tools server that this agent shows its model
 * @param approvalTools those of them whose call is a proposal: a person decides before anything follows from it
 * @param pins for each offered tool, the fingerprint of the words the agent was tried with
 * @param maxSteps model calls for one request, before and after a wait together
 * @param maxTokens input and output tokens for one request
 * @param maxDuration working time for one request. Time spent waiting for a person is not counted.
 */
@ConfigurationProperties("nimbus.credits")
public record CreditSettings(List<String> offeredTools, List<String> approvalTools, Map<String, String> pins, int maxSteps,
        int maxTokens, Duration maxDuration) {
}
