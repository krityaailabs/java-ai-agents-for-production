package mobile.nimbus.customer;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CustomerController {

    /** Field names follow the table columns. That is how the service was written. */
    public record Customer(int custId, String custNm, String msisdn, String planCd, String stat) {
    }

    private final JdbcClient jdbc;

    public CustomerController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/customers/{custId}")
    public ResponseEntity<Customer> byId(@PathVariable int custId) {
        return this.jdbc.sql("SELECT cust_id, cust_nm, msisdn, plan_cd, stat FROM cust_mst WHERE cust_id = ?")
            .param(custId)
            .query((rs, row) -> new Customer(rs.getInt("cust_id"), rs.getString("cust_nm"),
                    rs.getString("msisdn"), rs.getString("plan_cd"), rs.getString("stat")))
            .optional()
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
