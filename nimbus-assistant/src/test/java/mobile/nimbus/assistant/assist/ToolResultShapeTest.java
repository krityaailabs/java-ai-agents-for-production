package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.summary.RecordedBills;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The full tools return the service's own Bill record, so every field of it goes to the model
 * and to the provider. This test lists those fields. Whoever adds one to the record has to
 * come here and decide, on purpose, that the model should see it.
 */
class ToolResultShapeTest {

    @Test
    void theModelSeesExactlyTheseFieldsOfABillAndNoOthers() {
        Bill bill = RecordedBills.of(1042).getLast();

        JsonNode json = JsonMapper.builder().build().valueToTree(bill);

        assertThat(List.copyOf(json.propertyNames())).containsExactlyInAnyOrder("billId", "period", "amountDue",
                "dueDate", "status", "lines");
        assertThat(List.copyOf(json.get("lines").get(0).propertyNames())).containsExactlyInAnyOrder("code",
                "description", "amount");
    }
}
