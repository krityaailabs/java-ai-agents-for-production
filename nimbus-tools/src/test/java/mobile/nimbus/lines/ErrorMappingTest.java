package mobile.nimbus.lines;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpServer;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Busy;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.web.client.RestClient;

/**
 * The error mapping, tried over HTTP: a platform and a customer service that fail in the ways
 * that such systems fail, and what the rest of our service is told each time. Nothing is mocked
 * between the socket and the answer, so the exceptions are the ones that the libraries really throw.
 */
class ErrorMappingTest {

    /**
     * A page of HTML in place of a SOAP message makes the SOAP library log SEVERE through
     * java.util.logging, which these tests expect. The field keeps the logger from being collected.
     */
    static final java.util.logging.Logger SOAP_LIBRARY = java.util.logging.Logger.getLogger("com.sun.xml.messaging.saaj");

    static {
        SOAP_LIBRARY.setLevel(java.util.logging.Level.OFF);
    }

    static final Instant NOW = Instant.parse("2026-11-27T04:00:00Z");

    private final FakeProvisioning platform = new FakeProvisioning();

    private HttpServer customerService;

    private volatile int customerStatus = 200;

    private volatile String customerBody = "{\"custId\":1042,\"custNm\":\"Meera Iyer\",\"msisdn\":\"+915550101042\",\"planCd\":\"PP-499\",\"stat\":\"A\"}";

    /** What the wrapper wrote to the log. The word after LINES is what an alarm is set on, so each test says which word it expects. */
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    private final Logger wrapper = (Logger) LoggerFactory.getLogger(LegacyLines.class);

    private Level wrapperLevel;

    private String said() {
        return this.log.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    private Lines lines;

    @BeforeEach
    void start() throws Exception {
        this.customerService = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.customerService.createContext("/customers/", exchange -> {
            byte[] body = this.customerBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(this.customerStatus, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        this.customerService.start();
        this.log.start();
        this.wrapper.addAppender(this.log);
        this.wrapperLevel = this.wrapper.getLevel();
        this.wrapper.setLevel(Level.INFO);
        this.wrapper.setAdditive(false);
        this.lines = new LegacyLines(
                new Customers(RestClient.builder(), "http://localhost:" + this.customerService.getAddress().getPort()),
                new Provisioning(new WebServiceTemplateBuilder(), this.platform.url(), Duration.ofSeconds(2), Duration.ofMillis(600)),
                mock(LineEvents.class), InstantSource.fixed(NOW), Duration.ofSeconds(7));
    }

    @AfterEach
    void stop() {
        this.wrapper.detachAppender(this.log);
        this.wrapper.setLevel(this.wrapperLevel);
        this.wrapper.setAdditive(true);
        this.platform.close();
        this.customerService.stop(0);
    }

    @Test
    void anAnswerIsAnAnswer() {
        assertThat(this.lines.of(1042)).isEqualTo(new Known(Line.of("1042", State.WORKING), NOW));
        assertThat(said()).isEmpty();
    }

    @Test
    void theFaultThatSaysBusyIsBusy() {
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Server", "PRV-503 Network element busy"));

        assertThat(this.lines.of(1042)).isEqualTo(new Busy());
        assertThat(said()).startsWith("LINES busy");
    }

    @Test
    void theSameFaultBehindAProxyThatSaysOkIsBusyToo() {
        this.platform.answers(200, FakeProvisioning.fault("soapenv:Server", "PRV-503 Network element busy"));

        assertThat(this.lines.of(1042)).isEqualTo(new Busy());
        assertThat(said()).startsWith("LINES busy");
    }

    @Test
    void aFaultThatBlamesOurRequestIsNotSomethingToAskAgainFor() {
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Client", "PRV-400 msisdn is required"));

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES refused");
    }

    @Test
    void aFaultWithACodeThatNobodyHasSeenIsNotBusy() {
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Server", "PRV-777 Subscriber migrated"));

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES failed");
    }

    @Test
    void aPageOfHtmlFromSomethingInFrontOfThePlatformIsNoAnswer() {
        this.platform.answers(502, "text/html", "<html><body><h1>502 Bad Gateway</h1></body></html>");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
    }

    @Test
    void aPageOfHtmlThatClaimsToBeOkIsNoAnswerEither() {
        this.platform.answers(200, "text/html", "<html><body><h1>Maintenance</h1></body></html>");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
    }

    @Test
    void aWordForALineThatNobodyHasExplainedIsNoAnswer() {
        this.platform.answers(200, FakeProvisioning.lineStatus("+915550101042", "SUSPENDED"));

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
    }

    @Test
    void anAnswerThatComesAfterTheLimitIsNoAnswer() {
        this.platform.after(3000);

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES silent").doesNotContain("null");
    }

    @Test
    void nobodyAtTheAddressIsNoAnswer() {
        this.platform.close();

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES silent").doesNotContain("null");
    }

    @Test
    void aCustomerServiceThatFailsIsNoAnswerAndTheNetworkIsNotAsked() {
        this.customerStatus = 500;

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(this.platform.requests).isEmpty();
        assertThat(said()).startsWith("LINES refused");
    }

    @Test
    void aNotFoundWithAPageInItIsNotTheCustomerServiceSayingNoSuchCustomer() {
        this.customerStatus = 404;
        this.customerBody = "{\"error\":\"Not Found\",\"path\":\"/customers/1042\"}";

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES refused");
    }

    @Test
    void anEmptyAnswerFromTheCustomerServiceIsNoAnswer() {
        this.customerBody = "";

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
    }

    @Test
    void anAnswerAboutAnotherCustomerIsNoAnswer() {
        this.customerBody = this.customerBody.replace("\"custId\":1042", "\"custId\":1043");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
    }

    @Test
    void anAnswerWithADoctypeIsNoAnswerAndItsEntitiesAreNotRead() throws Exception {
        // If the parser read the file that the entity names, the line would be ACTIVE: a line that works.
        Path file = Files.createTempFile("entity", ".txt");
        Files.writeString(file, "ACTIVE");
        String answer = FakeProvisioning.lineStatus("+915550101042", "&word;");
        String doctype = "<!DOCTYPE soapenv:Envelope [<!ENTITY word SYSTEM \"" + file.toUri() + "\">]>";
        this.platform.answers(200, answer.startsWith("<?xml") ? answer.replaceFirst("\\?>", "?>" + doctype) : doctype + answer);

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        assertThat(said()).startsWith("LINES unreadable");
        Files.delete(file);
    }

}
