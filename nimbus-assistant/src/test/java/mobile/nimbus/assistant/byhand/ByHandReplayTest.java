package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The section 2 calls, run from recordings: real HTTP to a local server, no key, no network. */
@SpringBootTest(properties = { "nimbus.replay.port=18097", "nimbus.replay.max-delay-ms=0" })
class ByHandReplayTest {

    @Autowired
    ByHandController byHand;

    @Test
    void theHandBuiltBodyWorksWhileTheInstructionsFitOnOneLine() throws Exception {
        assertThat(this.byHand.raw(1)).startsWith("HTTP 200").contains("\"type\" : \"output_text\"");
    }

    @Test
    void theHandBuiltBodyIsRejectedOnceTheInstructionsHaveALineBreak() throws Exception {
        assertThat(this.byHand.raw(2)).startsWith("HTTP 400").contains("invalid_json");
    }

    @Test
    void withRecordsTheSameTwoLineInstructionsGoThrough() throws Exception {
        assertThat(this.byHand.typed(2, "low")).contains("status:        completed").contains("470.82");
    }
}
