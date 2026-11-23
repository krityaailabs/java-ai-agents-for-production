package mobile.nimbus.assistant.experiments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class BillLineTest {

    @Test
    void readsTheAgreedFormIntoAValue() {
        BillLine line = BillLine.parse("AMOUNT=1249.62 CURRENCY=INR DUE=2026-11-05 STATUS=UNPAID");

        assertThat(line).isEqualTo(new BillLine(new BigDecimal("1249.62"), "INR", LocalDate.of(2026, 11, 5), "UNPAID"));
    }

    @Test
    void refusesAFriendlySentence() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> BillLine.parse("You owe INR 1,249.62 for bill 90311, due by November 5, 2026."));
    }

    @Test
    void refusesADateThatFitsThePatternButNotTheCalendar() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> BillLine.parse("AMOUNT=1249.62 CURRENCY=INR DUE=2026-13-40 STATUS=UNPAID"));
        assertThat(Experiments.matchesTheBill("AMOUNT=1249.62 CURRENCY=INR DUE=2026-13-40 STATUS=UNPAID")).isFalse();
    }

    @Test
    void aWellFormedLineWithTheWrongAmountParsesButDoesNotMatchTheBill() {
        String wellFormedAndWrong = "AMOUNT=1294.62 CURRENCY=INR DUE=2026-11-05 STATUS=UNPAID";

        assertThat(BillLine.parse(wellFormedAndWrong)).isNotNull();
        assertThat(Experiments.matchesTheBill(wellFormedAndWrong)).isFalse();
    }
}
