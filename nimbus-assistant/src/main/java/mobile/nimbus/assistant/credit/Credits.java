package mobile.nimbus.assistant.credit;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Parking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The proposals for a credit, each with the run that made it. A run of the credit agent that has
 * made a proposal is handed over to this class, and waits here as a row in the database: a
 * restart loses nothing, and every instance of the service sees the same rows.
 */
@Component
public class Credits implements Parking {

    private static final Logger log = LoggerFactory.getLogger(Credits.class);

    static final JsonMapper JSON = JsonMapper.builder().build();

    public static final String WAITING = "WAITING";

    public static final String APPROVED = "APPROVED";

    public static final String REJECTED = "REJECTED";

    public static final String EXPIRED = "EXPIRED";

    /** Approved, and written into billing. */
    public static final String APPLIED = "APPLIED";

    /** Approved, and then turned down by the tools server: the bill had changed while the proposal waited, for example. */
    public static final String REFUSED = "REFUSED";

    /**
     * Never a proposal: the request found another proposal open for the same charge, and was closed at once. The
     * row keeps the request and says which proposal was open (section 17).
     */
    public static final String DUPLICATE = "DUPLICATE";

    /** Section 17. Written, and an adviser has asked for it to be taken back. Billing has not confirmed that yet. */
    public static final String REVERSING = "REVERSING";

    /** Written, and taken back: billing has a credit of the opposite amount beside it. */
    public static final String REVERSED = "REVERSED";

    /**
     * One proposal.
     *
     * @param reference what the customer is given to ask again with. It is the name of the run.
     * @param request what the customer wrote
     * @param reason the model's sentence for the person who decides. It is the model's, and nobody has checked it.
     * @param chargeAmount the whole charge, as billing has it
     * @param amount what is proposed
     * @param decidedBy who decided: the login of the adviser's token. Null while nobody has.
     * @param decidedNote the sentence that came with the decision
     * @param sameCharge how many other proposals for the same charge of the same bill are waiting or were approved
     * @param appliedNote why the tools server turned an approved proposal down; otherwise null
     * @param answer what the customer was told in the end; null until then
     * @param sameAs for a DUPLICATE, the proposal that was open for the same charge; otherwise null
     * @param reversalBy the adviser who asked for a written credit to be taken back; otherwise null
     * @param reversalNote why, for the customer
     * @param signs what the screen found in the request that looks like words for the model, one sign after another;
     *        null for none. A reason for the adviser to read the request itself, not a verdict.
     */
    public record Credit(String reference, int customerId, String request, int billId, String chargeCode,
            String description, BigDecimal chargeAmount, BigDecimal amount, String reason, String status, Instant since,
            String decidedBy, String decidedNote, Instant decidedAt, int sameCharge, String appliedNote, String answer,
            String sameAs, String reversalBy, String reversalNote, String signs) {

        /** A proposal whose request had no signs. */
        public Credit(String reference, int customerId, String request, int billId, String chargeCode, String description,
                BigDecimal chargeAmount, BigDecimal amount, String reason, String status, Instant since, String decidedBy,
                String decidedNote, Instant decidedAt, int sameCharge, String appliedNote, String answer, String sameAs,
                String reversalBy, String reversalNote) {
            this(reference, customerId, request, billId, chargeCode, description, chargeAmount, amount, reason, status, since,
                    decidedBy, decidedNote, decidedAt, sameCharge, appliedNote, answer, sameAs, reversalBy, reversalNote, null);
        }
    }

    private static final String COLUMNS = "id, customer_id, request, bill_id, charge_code, description, charge_amount, "
            + "amount, reason, status, created_at, signs";

    /** The columns of one proposal, and beside them how many other live proposals are for the same charge. */
    private static final String SELECT = "SELECT " + COLUMNS + ", decided_by, decided_note, decided_at, applied_note, answer, same_as, reversal_by, reversal_note, "
            + "(SELECT COUNT(*) FROM asst_credit other WHERE other.bill_id = one.bill_id AND other.charge_code = one.charge_code "
            + "AND other.id <> one.id AND other.status NOT IN ('REJECTED', 'EXPIRED', 'DUPLICATE', 'REVERSED')) AS same_charge FROM asst_credit one ";

    private final JdbcClient jdbc;

    private final TransactionTemplate together;

    private final CreditAudit audit;

    private final Duration expireAfter;

    /** What the agent is made of, for the trail. Null where nobody gave it, as in tests of this class alone. */
    private final MadeWith madeWith;

    public Credits(JdbcClient jdbc, PlatformTransactionManager transactions, CreditAudit audit,
            @Value("${nimbus.credits.expire-after}") Duration expireAfter) {
        this(jdbc, transactions, audit, expireAfter, null);
    }

    @Autowired
    public Credits(JdbcClient jdbc, PlatformTransactionManager transactions, CreditAudit audit,
            @Value("${nimbus.credits.expire-after}") Duration expireAfter, MadeWith madeWith) {
        this.jdbc = jdbc;
        // Every change to a proposal and its entry in the audit trail are one transaction: both happen, or neither.
        this.together = new TransactionTemplate(transactions);
        this.audit = audit;
        this.expireAfter = expireAfter;
        this.madeWith = madeWith;
    }

    /** What the audit trail calls the parts of this service. A person is called what the advisers' screen called them. */
    static final String AGENT = "credit-agent";

    static final String DESK = "credit-desk";

    static final String SWEEP = "sweep";

    @Override
    public String park(Parked parked) {
        // What the tools server returned when it checked the proposal: the charge as billing has it.
        JsonNode checked = JSON.readTree(parked.proposal().checked());
        if (!checked.path("billId").isInt() || !checked.path("chargeAmount").isNumber() || !checked.path("amount").isNumber()) {
            // Not what the tools server promises to return. Nothing that cannot be read is put in front of a person.
            throw new IllegalStateException("The check of a proposal returned something that is not a checked proposal");
        }
        var one = new Credit(parked.runId(), parked.customerId(), parked.question(), checked.path("billId").asInt(),
                // Section 22: the charge as a person may read it. The description as billing returned it stays in the trail.
                checked.path("chargeCode").asString(),
                ChargeNames.forPeople(checked.path("chargeCode").asString(), checked.path("description").asString()),
                checked.path("chargeAmount").decimalValue().setScale(2), checked.path("amount").decimalValue().setScale(2),
                checked.path("reason").asString(), WAITING, Instant.now(), null, null, null, 0, null, null, null, null, null,
                // What was found in this run, written down with it before its first model call (see RunState).
                parked.flags().isEmpty() ? null : String.join("; ", parked.flags()));
        if (one.chargeCode().isBlank() || one.amount().signum() <= 0 || one.amount().compareTo(one.chargeAmount()) > 0) {
            throw new IllegalStateException("The check of a proposal returned a proposal that breaks its own rules");
        }
        ObjectNode detail = JSON.createObjectNode().put("customerId", one.customerId()).put("request", one.request());
        if (one.signs() != null) {
            detail.put("signs", one.signs());
        }
        // Two things side by side: what the model asked for, in its own words, and what billing has.
        detail.set("proposedByTheModel", JSON.readTree(parked.proposal().arguments()));
        detail.set("checkedAgainstBilling", checked);
        // What proposed it, and what it had read before it did. The run that holds this is deleted once the customer
        // is answered; the trail is what is left for whoever has to answer for the credit later.
        if (this.madeWith != null) {
            try {
                detail.set("madeWith", this.madeWith.describe());
            }
            catch (RuntimeException undescribed) {
                // Like the detail below: a setting that is missing must not cost the customer the proposal.
                log.warn("What proposed {} could not be described for the trail", parked.runId(), undescribed);
                detail.put("madeWith", "could not be described: " + undescribed.getClass().getSimpleName());
            }
        }
        try {
            detail.set("lookedAt", lookedAt(parked));
        }
        catch (RuntimeException unreadable) {
            // Detail the trail cannot read must not cost the customer the proposal. The trail says so, and the log says why.
            log.warn("The run of proposal {} could not be read for the trail", parked.runId(), unreadable);
            detail.put("lookedAt", "the run could not be read: " + unreadable.getClass().getSimpleName());
        }
        // Section 17: a run that was taken over after it had proposed proposes again, under its own name. That is this
        // proposal, made once: it is answered as it stands.
        Optional<Credit> already = find(one.reference());
        if (already.isPresent()) {
            log.info("CREDIT {} was proposed before by the same run: nothing new", one.reference());
            return sentence(already.get());
        }
        // Two requests for one charge can be here at the same moment, on two instances. The database lets one
        // proposal for a charge be open (schema-postgresql.sql). The other request learns which one, and is closed.
        for (int tries = 1; ; tries++) {
            try {
                this.together.executeWithoutResult(transaction -> {
                    insert(one, parked.run());
                    this.audit.append(one.reference(), "PROPOSED", AGENT, detail.toString(), one.since());
                });
                return meanwhile(one);
            }
            catch (DuplicateKeyException open) {
                // Section 17: the same run, parked a moment ago by the execution that was taken over. It is this proposal.
                Optional<Credit> same = find(one.reference());
                if (same.isPresent()) {
                    return sentence(same.get());
                }
                Optional<Credit> other = openFor(one.billId(), one.chargeCode());
                if (other.isEmpty()) {
                    if (tries < 5) {
                        // The open one was closed a moment ago. Then this request may be the proposal after all.
                        continue;
                    }
                    // Refused as a second proposal five times, and never an open one to name: not a state this code knows.
                    throw new IllegalStateException("The proposal " + one.reference() + " conflicts with an open one that cannot be found");
                }
                String sameAs = other.get().reference();
                Credit closed = new Credit(one.reference(), one.customerId(), one.request(), one.billId(), one.chargeCode(),
                        one.description(), one.chargeAmount(), one.amount(), one.reason(), DUPLICATE, one.since(), null, null,
                        null, 0, null, null, sameAs, null, null, one.signs());
                this.together.executeWithoutResult(transaction -> {
                    // Kept, and closed at once, without the run: nobody goes on with it, and it holds the conversation.
                    insert(closed, "");
                    this.audit.append(one.reference(), "PROPOSED", AGENT, detail.toString(), one.since());
                    this.audit.append(one.reference(), DUPLICATE, AGENT,
                            JSON.createObjectNode().put("openProposal", sameAs).toString(), one.since());
                });
                log.info("CREDIT {} not opened: proposal {} is open for the charge {} of bill {}", one.reference(), sameAs,
                        one.chargeCode(), one.billId());
                return sentence(closed);
            }
        }
    }

    private void insert(Credit one, String run) {
        this.jdbc.sql("INSERT INTO asst_credit (" + COLUMNS + ", run, same_as) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(one.reference(), one.customerId(), one.request(), one.billId(), one.chargeCode(), one.description(),
                    one.chargeAmount(), one.amount(), one.reason(), one.status(), Timestamp.from(one.since()), one.signs(), run,
                    one.sameAs())
            .update();
    }

    /** The proposal for this charge that is still open: waiting for a person, or approved and not written yet. */
    Optional<Credit> openFor(int billId, String chargeCode) {
        return this.jdbc.sql(SELECT + "WHERE one.bill_id = ? AND one.charge_code = ? AND one.status IN ('WAITING', 'APPROVED') "
                + "ORDER BY one.created_at, one.id")
            .params(billId, chargeCode)
            .query(Credits::credit)
            .list()
            .stream()
            .findFirst();
    }

    /**
     * The tool calls of a run whose results the model had read before it proposed, each with what the tool returned,
     * as the model was given it.
     * The tools read billing, and billing's rows change: a bill is paid, a credit is added. So the result is kept
     * as it was at that moment, and not looked up again later.
     */
    static JsonNode lookedAt(Parked parked) {
        List<JsonNode> items = new ArrayList<>();
        JSON.readTree(parked.run()).path("conversation").forEach(items::add);
        Map<String, String> results = new HashMap<>();
        int proposal = items.size();
        for (int i = 0; i < items.size(); i++) {
            JsonNode item = items.get(i);
            // An output that is null or missing is no result, and not a result that says "null".
            if (item.path("type").asString().equals("function_call_output") && !item.path("output").isNull()
                    && !item.path("output").isMissingNode()) {
                results.put(item.path("call_id").asString(), item.path("output").asString());
            }
            if (item.path("type").asString().equals("function_call") && item.path("call_id").asString().equals(parked.proposal().callId())) {
                proposal = Math.min(proposal, i);
            }
        }
        if (proposal == items.size()) {
            // Without the proposal's own call, nothing tells what came before it. Said so, rather than guessed.
            return JSON.getNodeFactory().textNode("the proposal's call is not in the saved run");
        }
        // The reply that holds the proposal may hold other calls too. Their results came after the model had
        // proposed, so the model never read them before it did: the reply's items are left out.
        int reply = proposal;
        while (reply > 0 && sameReply(items.get(reply - 1))) {
            reply--;
        }
        ArrayNode calls = JSON.createArrayNode();
        for (JsonNode item : items.subList(0, reply)) {
            if (!item.path("type").asString().equals("function_call")) {
                continue;
            }
            ObjectNode call = calls.addObject().put("tool", item.path("name").asString());
            String arguments = item.path("arguments").asString("");
            try {
                call.set("arguments", JSON.readTree(arguments));
            }
            catch (JacksonException notJson) {
                // A model sometimes sends arguments that are not JSON; the loop asked it again. Kept as sent.
                call.put("argumentsAsSent", arguments);
            }
            if (!results.containsKey(item.path("call_id").asString())) {
                // A call the loop never answered: no result, which is not the same as an empty one.
                call.putNull("result");
                continue;
            }
            String result = results.get(item.path("call_id").asString());
            int characters = result.codePointCount(0, result.length());
            if (characters > MAX_RESULT) {
                call.put("resultCutAfter", MAX_RESULT).put("resultLength", characters);
                result = result.substring(0, result.offsetByCodePoints(0, MAX_RESULT));
            }
            call.put("result", result);
        }
        return calls;
    }

    /** The most of one tool result that goes into the trail, in characters. A bill is far shorter. */
    static final int MAX_RESULT = 4000;

    /** Whether an item of the conversation is a part of a reply of the model: a call, a reasoning item or the model's words. */
    private static boolean sameReply(JsonNode item) {
        String type = item.path("type").asString();
        return type.equals("function_call") || type.equals("reasoning")
                || (type.equals("message") && item.path("role").asString().equals("assistant"));
    }

    /** What the customer is told while a proposal waits. Written by us, from what billing has, and not by the model. */
    static String meanwhile(Credit one) {
        return "I have asked an adviser to decide on a credit of ₹%s for the charge \"%s\" on bill %d. Nothing has been changed yet. Your reference is %s."
            .formatted(one.amount().toPlainString(), one.description(), one.billId(), one.reference());
    }

    /**
     * What the customer is told about a proposal, whatever has become of it. Every sentence is ours.
     * It is what the customer reads until the model has written an answer, and when the model cannot.
     */
    static String sentence(Credit one) {
        String what = "a credit of ₹%s for the charge \"%s\" on bill %d".formatted(one.amount().toPlainString(),
                one.description(), one.billId());
        return switch (one.status()) {
            case WAITING -> meanwhile(one);
            // Approved, and billing has not confirmed it. It may be written already: the answer can have been lost.
            case APPROVED -> "An adviser has approved " + what + ". It is being applied: it will show on your next bill, "
                    + "or an adviser will get back to you.";
            case APPLIED -> "An adviser has approved " + what + ". It will show on your next bill.";
            case REFUSED -> "An adviser approved " + what + ", but it could not be applied. An adviser will get back to you.";
            case REJECTED -> "An adviser has looked at your request for " + what + " and decided against it: " + one.decidedNote();
            case EXPIRED -> "Nobody decided in time on your request for " + what + ". Nothing was changed. Please ask again.";
            case REVERSING -> "An adviser has taken back " + what + ": " + one.reversalNote() + " It is being changed in billing.";
            case REVERSED -> "An adviser has taken back " + what + ": " + one.reversalNote() + " Your next bill will show it.";
            case DUPLICATE -> ("You have asked about this charge already. Your request for a credit for the charge \"%s\" on bill %d "
                    + "is open under reference %s. Nothing new was added.").formatted(one.description(), one.billId(), one.sameAs());
            default -> throw new IllegalStateException("A proposal with the status " + one.status());
        };
    }

    /** Oldest first: whoever has waited longest is decided first. */
    public List<Credit> waiting() {
        return this.jdbc.sql(SELECT + "WHERE one.status = 'WAITING' ORDER BY one.created_at, one.id").query(Credits::credit).list();
    }

    public Optional<Credit> find(String reference) {
        return this.jdbc.sql(SELECT + "WHERE one.id = ?").param(reference).query(Credits::credit).optional();
    }

    /**
     * Tries to be the one decision on a proposal. The database changes the row for exactly one
     * caller, however many advisers press a button at the same moment, and on however many
     * instances of the service. A proposal whose time is up cannot be decided any more.
     *
     * @param by who decides: the adviser's login
     * @param identity where the name comes from, for the trail
     * @param note the sentence that goes with the decision
     * @return true for the one caller whose decision it now is
     */
    public boolean decide(String reference, boolean approve, String by, String identity, String note, Instant now) {
        return this.together.execute(transaction -> {
            boolean mine = this.jdbc.sql("""
                    UPDATE asst_credit SET status = ?, decided_by = ?, decided_note = ?, decided_at = ?
                    WHERE id = ? AND status = 'WAITING' AND created_at > ?""")
                .params(approve ? APPROVED : REJECTED, by, note, Timestamp.from(now), reference,
                        Timestamp.from(now.minus(this.expireAfter)))
                .update() == 1;
            if (mine) {
                ObjectNode detail = JSON.createObjectNode().put("decision", approve ? APPROVED : REJECTED).put("note", note);
                detail.put("identity", identity);
                this.audit.append(reference, "DECIDED", by, detail.toString(), now);
            }
            return mine;
        });
    }

    /**
     * Notes what came of an approved proposal at billing: APPLIED, or REFUSED with the reason. Only
     * an approved proposal can become either, and only once.
     */
    public boolean settled(String reference, String status, String note, Instant now) {
        return this.together.execute(transaction -> {
            boolean mine = this.jdbc
                .sql("UPDATE asst_credit SET status = ?, applied_note = ?, applied_at = ? WHERE id = ? AND status = 'APPROVED'")
                .params(status, note == null || note.length() <= 400 ? note : note.substring(0, 400), Timestamp.from(now), reference)
                .update() == 1;
            if (mine) {
                Credit one = find(reference).orElseThrow();
                ObjectNode detail = JSON.createObjectNode().put("billId", one.billId()).put("chargeCode", one.chargeCode())
                    .put("amount", one.amount()).put("approvedBy", one.decidedBy()).put("referenceSentToBilling", reference)
                    .put("note", note);
                this.audit.append(reference, status, DESK, detail.toString(), now);
            }
            return mine;
        });
    }

    /**
     * Notes that billing was asked to write an approved credit and did not confirm. Nothing about
     * the proposal changes. The trail still has to say that it was tried, and when.
     */
    public void notConfirmed(String reference, String what, Instant now) {
        this.together.executeWithoutResult(transaction -> this.audit.append(reference, "NOT_CONFIRMED", DESK,
                JSON.createObjectNode().put("what", what).toString(), now));
    }

    /** Notes that the tools server did not start an approved credit, because the desk would have stopped waiting first. */
    public void notStarted(String reference, Instant now) {
        this.together.executeWithoutResult(transaction -> this.audit.append(reference, "NOT_STARTED", DESK,
                JSON.createObjectNode().put("what", "not enough time left to write; nothing was written").toString(), now));
    }

    /** Notes that an approved credit was not tried, because writes had failed too often of late (the breaker was open). */
    public void notTried(String reference, Instant now) {
        this.together.executeWithoutResult(transaction -> this.audit.append(reference, "NOT_TRIED", DESK,
                JSON.createObjectNode().put("what", "writes had failed too often of late; billing was not asked").toString(), now));
    }

    /**
     * Writes down what the customer is told in the end, once. The run is deleted in the same
     * statement: it holds the customer's whole conversation, and from here on nobody needs it.
     *
     * @return true for the one caller whose answer it now is
     */
    public boolean answered(String reference, String answer, boolean byTheModel, Instant now) {
        return this.together.execute(transaction -> {
            boolean mine = this.jdbc.sql("""
                    UPDATE asst_credit SET answer = ?, answered_at = ?, run = ''
                    WHERE id = ? AND answer IS NULL AND status IN ('APPLIED', 'REFUSED', 'REJECTED')""")
                .params(answer, Timestamp.from(now), reference)
                .update() == 1;
            if (mine) {
                ObjectNode detail = JSON.createObjectNode().put("answer", answer)
                    .put("writtenBy", byTheModel ? "the model, and checked" : "this service: a sentence of ours");
                if (byTheModel && this.madeWith != null) {
                    detail.set("madeWith", this.madeWith.describe());
                }
                this.audit.append(reference, "ANSWERED", AGENT, detail.toString(), now);
            }
            return mine;
        });
    }

    /**
     * Closes every proposal that has waited longer than a proposal may. The same condition as in
     * the decision, the other way round: a proposal is decided or it expires, never both.
     *
     * @return how many were closed
     */
    public int expire(Instant now) {
        Timestamp limit = Timestamp.from(now.minus(this.expireAfter));
        List<String> late = this.jdbc.sql("SELECT id FROM asst_credit WHERE status = 'WAITING' AND created_at <= ?")
            .param(limit)
            .query(String.class)
            .list();
        int closed = 0;
        // One at a time, each with its entry in the trail. A proposal that was decided a moment ago is passed over.
        for (String reference : late) {
            closed += this.together.execute(transaction -> {
                boolean mine = this.jdbc
                    // The run goes with it: nobody will go on with it, and it holds the customer's conversation.
                    .sql("UPDATE asst_credit SET status = 'EXPIRED', run = '' WHERE id = ? AND status = 'WAITING' AND created_at <= ?")
                    .params(reference, limit)
                    .update() == 1;
                if (mine) {
                    this.audit.append(reference, EXPIRED, SWEEP, "{\"after\":\"" + this.expireAfter + "\"}", now);
                }
                return mine ? 1 : 0;
            });
        }
        return closed;
    }

    /**
     * Claims approved credits that are not written, for one pass of the job of section 17: those decided at least
     * {@code after} ago that have never been tried by the job, and those whose next try is due. Each claimed row gets its
     * next try set to the end of a lease, in the same transaction, and its count of tries goes up. Rows that another
     * instance has locked at this moment are passed over, not waited for (SKIP LOCKED). The work itself is done after
     * the commit, outside any transaction: if the instance dies while it works, the lease ends and somebody else claims
     * the row again.
     *
     * @return the references claimed, oldest decision first
     */
    public List<String> claimStuck(Instant now, java.time.Duration after, java.time.Duration lease, int maxTries, int batch) {
        return this.together.execute(transaction -> {
            List<String> claimed = this.jdbc.sql("""
                    SELECT id FROM asst_credit
                    WHERE status IN ('APPROVED', 'REVERSING') AND COALESCE(tries, 0) < ?
                      AND ((next_try_at IS NULL AND COALESCE(reversal_at, decided_at) <= ?) OR next_try_at <= ?)
                    ORDER BY decided_at, id LIMIT ? FOR UPDATE SKIP LOCKED""")
                .params(maxTries, Timestamp.from(now.minus(after)), Timestamp.from(now), batch)
                .query(String.class)
                .list();
            for (String reference : claimed) {
                this.jdbc.sql("UPDATE asst_credit SET tries = COALESCE(tries, 0) + 1, next_try_at = ? WHERE id = ?")
                    .params(Timestamp.from(now.plus(lease)), reference)
                    .update();
            }
            return claimed;
        });
    }

    /**
     * Section 17. An adviser asks for a credit that was written to be taken back. Only a written credit, and only once:
     * the same kind of statement as the decision. The job's count of tries starts again for this step.
     *
     * @return true for the one caller whose request it now is
     */
    public boolean reverse(String reference, String by, String identity, String note, Instant now) {
        return this.together.execute(transaction -> {
            boolean mine = this.jdbc.sql("""
                    UPDATE asst_credit SET status = 'REVERSING', reversal_by = ?, reversal_note = ?, reversal_at = ?, tries = 0,
                        next_try_at = NULL
                    WHERE id = ? AND status = 'APPLIED'""")
                .params(by, note, Timestamp.from(now), reference)
                .update() == 1;
            if (mine) {
                this.audit.append(reference, "REVERSAL_ASKED", by,
                        JSON.createObjectNode().put("note", note).put("identity", identity).toString(), now);
            }
            return mine;
        });
    }

    /** Notes what came of a reversal at billing: REVERSED, or back to APPLIED when billing refused it. Once. */
    public boolean reversed(String reference, boolean taken, String note, Instant now) {
        return this.together.execute(transaction -> {
            // Taken back, it is closed: the run goes, as with every closed proposal, even when no answer was written.
            boolean mine = this.jdbc.sql("UPDATE asst_credit SET status = ?, run = CASE WHEN ? THEN '' ELSE run END WHERE id = ? AND status = 'REVERSING'")
                .params(taken ? REVERSED : APPLIED, taken, reference)
                .update() == 1;
            if (mine) {
                this.audit.append(reference, taken ? REVERSED : "REVERSAL_REFUSED", DESK, JSON.createObjectNode()
                    .put("referenceSentToBilling", reference + "/reversal").put("note", note).toString(), now);
            }
            return mine;
        });
    }

    /** How often the job has tried this credit. */
    public int triesOf(String reference) {
        return this.jdbc.sql("SELECT COALESCE(tries, 0) FROM asst_credit WHERE id = ?").param(reference).query(Integer.class).single();
    }

    /**
     * After a pass that did not write it: the next try of an approved credit, or none, when it has been tried as often as
     * it may be. Then it is a person's, and the trail says so once. Only while the lease of this claim holds: a worker whose
     * lease ran out, and whose credit another instance claimed meanwhile, changes nothing.
     *
     * @param leaseEnds the end of the lease that this worker's claim set
     * @return false when the claim was no longer this worker's
     */
    public boolean tryAgainAt(String reference, Instant leaseEnds, Instant next, int maxTries, Instant now) {
        return this.together.execute(transaction -> {
            int changed = this.jdbc.sql("UPDATE asst_credit SET next_try_at = ? WHERE id = ? AND status IN ('APPROVED', 'REVERSING') AND next_try_at = ?")
                .params(Timestamp.from(next), reference, Timestamp.from(leaseEnds))
                .update();
            if (changed == 1 && triesOf(reference) >= maxTries) {
                this.audit.append(reference, "LEFT_FOR_A_PERSON", SWEEP,
                        JSON.createObjectNode().put("tries", maxTries).put("what", "tried as often as it may be; a person must look").toString(), now);
            }
            return changed == 1;
        });
    }

    /**
     * A claim that was not used: the breaker opened before this credit was tried. Its try is given back, and it is due again
     * at once. Only while the lease of the claim holds.
     */
    public void giveBack(String reference, Instant leaseEnds) {
        this.jdbc.sql("UPDATE asst_credit SET tries = tries - 1, next_try_at = NULL WHERE id = ? AND next_try_at = ? AND tries > 0")
            .params(reference, Timestamp.from(leaseEnds))
            .update();
    }

    /** Approved credits that the job has given up on: a person's work. */
    public List<Credit> leftForAPerson(int maxTries) {
        return this.jdbc.sql(SELECT + "WHERE one.status IN ('APPROVED', 'REVERSING') AND COALESCE(one.tries, 0) >= ? ORDER BY one.decided_at, one.id")
            .param(maxTries)
            .query(Credits::credit)
            .list();
    }

    /** The run of a proposal as it stopped: the text that the loop wrote when it handed the run over. */
    public Optional<String> runOf(String reference) {
        return this.jdbc.sql("SELECT run FROM asst_credit WHERE id = ?").param(reference).query(String.class).optional();
    }

    private static Credit credit(ResultSet row, int number) throws SQLException {
        return new Credit(row.getString("id"), row.getInt("customer_id"), row.getString("request"), row.getInt("bill_id"),
                row.getString("charge_code"), row.getString("description"), row.getBigDecimal("charge_amount"),
                row.getBigDecimal("amount"), row.getString("reason"), row.getString("status"),
                row.getTimestamp("created_at").toInstant(), row.getString("decided_by"), row.getString("decided_note"),
                row.getTimestamp("decided_at") == null ? null : row.getTimestamp("decided_at").toInstant(),
                row.getInt("same_charge"), row.getString("applied_note"), row.getString("answer"), row.getString("same_as"),
                row.getString("reversal_by"), row.getString("reversal_note"), row.getString("signs"));
    }

    /** Section 17: notes that the tools server turned the desk away (its token or its scope): nothing was written. */
    public void notAllowed(String reference, Instant now) {
        this.together.executeWithoutResult(transaction -> this.audit.append(reference, "NOT_ALLOWED", DESK,
                JSON.createObjectNode().put("what", "the tools server turned the desk away; nothing was written").toString(), now));
    }
}
