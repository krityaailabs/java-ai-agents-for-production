package mobile.nimbus.assistant.letters;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** What the model writes about one letter. Every description below is sent to the model with the letter. */
public record TriageReply(
        @JsonPropertyDescription("The one team that must act on the letter first.") Team team,
        @JsonPropertyDescription("The customer number exactly as the letter writes it, or an empty string.") String customerId,
        @JsonPropertyDescription("The bill or invoice number exactly as the letter writes it, or an empty string.") String billId,
        @JsonPropertyDescription("For a billing letter, the customer's question in one short sentence; otherwise an empty string.") String question) {

    public enum Team {

        billing, network, porting, general

    }
}
