package mobile.nimbus.assistant.credit;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Parking;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The proposals for a credit that wait for a person. A run of the credit agent that has made a
 * proposal is handed over to this class, and waits here.
 */
@Component
public class Credits implements Parking {

    static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * One proposal that waits.
     *
     * @param reference what the customer is given to ask again with. It is the name of the run.
     * @param request what the customer wrote
     * @param reason the model's sentence for the person who decides. It is the model's, and nobody has checked it.
     * @param chargeAmount the whole charge, as billing has it
     * @param amount what is proposed
     */
    public record Waiting(String reference, int customerId, String request, int billId, String chargeCode,
            String description, BigDecimal chargeAmount, BigDecimal amount, String reason, Instant since) {
    }

    private final Map<String, Waiting> waiting = new ConcurrentHashMap<>();

    @Override
    public String park(Parked parked) {
        // What the tools server returned when it checked the proposal: the charge as billing has it.
        JsonNode checked = JSON.readTree(parked.proposal().checked());
        var one = new Waiting(parked.runId(), parked.customerId(), parked.question(), checked.path("billId").asInt(),
                checked.path("chargeCode").asString(), checked.path("description").asString(),
                checked.path("chargeAmount").decimalValue().setScale(2), checked.path("amount").decimalValue().setScale(2),
                checked.path("reason").asString(), Instant.now());
        this.waiting.put(one.reference(), one);
        return meanwhile(one);
    }

    /** What the customer is told while a proposal waits. Written by us, from what billing has, and not by the model. */
    static String meanwhile(Waiting one) {
        return "I have asked an adviser to decide on a credit of ₹%s for the charge \"%s\" on bill %d. Nothing has been changed yet. Your reference is %s."
            .formatted(one.amount().toPlainString(), one.description(), one.billId(), one.reference());
    }

    /** Oldest first: whoever has waited longest is decided first. */
    public List<Waiting> waiting() {
        return this.waiting.values().stream().sorted(Comparator.comparing(Waiting::since)).toList();
    }

    public Optional<Waiting> find(String reference) {
        return Optional.ofNullable(this.waiting.get(reference));
    }

}
