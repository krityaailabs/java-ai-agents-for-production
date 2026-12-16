package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The one decision of the probe that needs no platform: which HTTP 500 is taken for the busy fault in record mode. */
class ProvisioningProbeTest {

    private static String fault(String text) {
        return "<soapenv:Envelope><soapenv:Body><soapenv:Fault><faultcode>soapenv:Server</faultcode><faultstring>" + text
                + "</faultstring></soapenv:Fault></soapenv:Body></soapenv:Envelope>";
    }

    @Test
    void theBusyFaultIsRecognisedByItsTextAndAnotherHttp500IsNot() {
        assertThat(ProvisioningProbe.saysBusy(fault("PRV-503 Network element busy"))).isTrue();
        assertThat(ProvisioningProbe.saysBusy(fault("PRV-500 Internal error"))).isFalse();
        assertThat(ProvisioningProbe.saysBusy("<html>The server is busy</html>")).isFalse();
    }

}
