package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Incident 08 of section 25: runs went on to the end, model calls and all, after the phone that
 * asked had hung up. The run here is a stand-in that tells an event every 100 ms for five
 * seconds, and stops as soon as its thread is interrupted, as the real loop does.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18250", "nimbus.replay.max-delay-ms=0" })
class HangUpTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @LocalServerPort
    int port;

    @MockitoBean
    AgentLoop loop;

    final CountDownLatch stopped = new CountDownLatch(1);

    final AtomicInteger told = new AtomicInteger();

    @BeforeEach
    void aRunThatTakesFiveSeconds() {
        doAnswer(call -> {
            RunListener listener = call.getArgument(2);
            for (int n = 0; n < 50 && !Thread.currentThread().isInterrupted(); n++) {
                listener.on(new RunEvent.ModelCalled(n * 100L, "asked for 1 tool call(s)", 100, 10));
                this.told.incrementAndGet();
                try {
                    Thread.sleep(100);
                }
                catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                }
            }
            if (Thread.currentThread().isInterrupted()) {
                this.stopped.countDown();
            }
            return null;
        }).when(this.loop).run(anyInt(), anyString(), any(RunListener.class));
    }

    @Test
    void aRunWhoseReaderHasHungUpStopsSoonAfter() throws Exception {
        String body = "{\"customerId\": 1042, \"question\": \"Is my newest bill paid?\"}";
        try (Socket phone = new Socket("localhost", this.port)) {
            OutputStream out = phone.getOutputStream();
            out.write(("POST /internal/selfservice/stream HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                    + "Accept: text/event-stream\r\nContent-Length: " + body.length() + "\r\n\r\n" + body)
                .getBytes(StandardCharsets.UTF_8));
            out.flush();
            var in = new BufferedReader(new InputStreamReader(phone.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null && !line.startsWith("data:")) {
                // The status line, the headers, and the name of the first event.
            }
            assertThat(line).as("the first event").isNotNull();
        }
        // The phone has hung up after the first event. The run has about 4.9 seconds of events left.

        assertThat(this.stopped.await(3, TimeUnit.SECONDS)).as("the run was stopped").isTrue();
        assertThat(this.told.get()).isLessThan(40);
    }
}
