package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KeywordRulesTest {

    @Test
    void theFirstTeamWithOneOfItsWordsGetsTheLetter() {
        assertThat(KeywordRules.team("No signal since Monday.")).isEqualTo("network");
        assertThat(KeywordRules.team("My BILL is wrong and there is no signal.")).isEqualTo("billing");
        assertThat(KeywordRules.team("How do I get my PAC?")).isEqualTo("porting");
    }

    @Test
    void aLetterWithNoneOfTheWordsGoesToTheGeneralTeam() {
        assertThat(KeywordRules.team("Please change my address.")).isEqualTo("general");
    }

    @Test
    void theRulesAreSureOnlyOfALetterWithTheWordsOfOneTeamThatIsNotBilling() {
        assertThat(KeywordRules.sureTeam("No signal since Monday.")).isEqualTo("network");
        assertThat(KeywordRules.sureTeam("My bill is fine, the signal is not.")).isEmpty();
        assertThat(KeywordRules.sureTeam("Is my bill paid?")).isEmpty();
        assertThat(KeywordRules.sureTeam("Please change my address.")).isEmpty();
    }
}
