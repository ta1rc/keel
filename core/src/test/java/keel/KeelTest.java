package keel;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** Runs against a real PostgreSQL, in a database created for this run. Mocks have no locks to get wrong. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = {"keel.workers=false", "keel.kafka=false", "keel.fraud-url=http://127.0.0.1:1",
                "keel.partner-timeout-ms=800", "server.port=18089"})
class KeelTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String server = System.getenv().getOrDefault("KEEL_TEST_SERVER", "jdbc:postgresql://127.0.0.1:55432/");
        String name = "keel_test_" + UUID.randomUUID().toString().substring(0, 8);
        try (var c = DriverManager.getConnection(server + "postgres", "postgres", "");
             var s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        }
        registry.add("spring.datasource.url", () -> server + name);
    }

    @Autowired PaymentService payments;
    @Autowired Transfers transfers;
    @Autowired AuditService audit;
    @Autowired Store store;
    @Autowired Clients clients;
    @Autowired Chaos chaos;
    @Autowired JdbcClient db;
    @LocalServerPort int port;

    String me;
    Caller customer, analyst, admin;

    @BeforeEach
    void people() {
        String id = UUID.randomUUID().toString().substring(0, 8);
        me = clients.create("c-" + id, Caller.Role.CUSTOMER);
        customer = new Caller("c-" + id, Caller.Role.CUSTOMER);
        clients.create("a-" + id, Caller.Role.ANALYST);
        analyst = new Caller("a-" + id, Caller.Role.ANALYST);
        clients.create("d-" + id, Caller.Role.ADMIN);
        admin = new Caller("d-" + id, Caller.Role.ADMIN);
        chaos.reset();
    }

    @AfterEach
    void booksStillBalance() {
        audit.seal();
        var report = audit.verify();
        assertTrue(report.ok(), report.toString());
    }

    long account(long funds) {
        long id = db.sql("INSERT INTO accounts (name, owner_client, created_at) VALUES ('t', ?, now() - interval "
                + "'1 year') RETURNING id").param(customer.name()).query(Long.class).single();
        if (funds > 0) payments.deposit(admin, UUID.randomUUID().toString(), id, funds);
        return id;
    }

    Payment pay(long from, long to, long amount) {
        return payments.pay(customer, UUID.randomUUID().toString(),
                new PaymentService.Request(from, to, amount, "", null));
    }

    static List<Object> parallel(int n, Callable<Object> task) throws Exception {
        try (var pool = Executors.newFixedThreadPool(20)) {
            var results = new ArrayList<>();
            for (var future : pool.invokeAll(java.util.Collections.nCopies(n, () -> {
                try {
                    return task.call();
                } catch (ApiException e) {
                    return e;
                }
            }))) results.add(future.get());
            return results;
        }
    }

    @Test
    void twentyRetriesPayOnce() throws Exception {
        long a = account(1000), b = account(0);
        var request = new PaymentService.Request(a, b, 100, "", null);
        var ids = parallel(20, () -> payments.pay(customer, "same", request).id());
        assertEquals(1, ids.stream().distinct().count());
        assertEquals(100, store.account(b).balance());
    }

    @Test
    void aRaceCannotOverspend() throws Exception {
        long a = account(1000), b = account(0);
        var results = parallel(40, () -> pay(a, b, 100));
        assertEquals(10, results.stream().filter(r -> r instanceof Payment).count());
        assertEquals(0, store.account(a).balance());
    }

    @Test
    void oppositePaymentsDoNotDeadlock() throws Exception {
        long a = account(10_000), b = account(10_000);
        var turn = new java.util.concurrent.atomic.AtomicInteger();
        var results = parallel(200, () -> turn.getAndIncrement() % 2 == 0 ? pay(a, b, 1) : pay(b, a, 1));
        assertTrue(results.stream().allMatch(r -> r instanceof Payment));
    }

    @Test
    void aReusedKeyWithDifferentDetailsIsRefused() {
        long a = account(1000), b = account(0);
        payments.pay(customer, "k", new PaymentService.Request(a, b, 1, "", null));
        assertThrows(ApiException.class,
                () -> payments.pay(customer, "k", new PaymentService.Request(a, b, 2, "", null)));
    }

    @Test
    void nobodyCanSpendFromTheBankOrFromSomeoneElse() {
        long mine = account(0);
        long cash = store.bankAccount("CASH");
        assertThrows(ApiException.class, () -> pay(cash, mine, 1000));
        long theirs = account(1000);
        var stranger = new Caller("someone-else", Caller.Role.CUSTOMER);
        assertThrows(ApiException.class, () -> payments.pay(stranger, "x",
                new PaymentService.Request(theirs, mine, 1, "", null)));
    }

    @Test
    void theApiHidesOtherPeoplesAccounts() {
        long mine = account(5);
        String other = clients.create("o-" + UUID.randomUUID(), Caller.Role.CUSTOMER);
        assertEquals(200, status(me, "/api/accounts/" + mine));
        assertEquals(404, status(other, "/api/accounts/" + mine));
        assertEquals(403, status(other, "/api/review/queue"));
        assertEquals(401, status("nonsense", "/api/accounts"));
    }

    int status(String key, String path) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(path).header("Authorization", "Bearer " + key)
                .exchange((q, r) -> r.getStatusCode().value());
    }

    @Test
    void aRejectedAttemptDoesNotMakeThePayeeFamiliar() {
        long a = account(10_000_000), mule = account(0);
        var first = pay(a, mule, 9_000_000); // the fallback rules hold this
        assertEquals("HELD", first.state());
        payments.decide(analyst, first.id(), false);
        var features = payments.features(store.account(a), store.account(mule), 9_000_000, Instant.now(), null);
        assertEquals(1.0, features.get("new_payee"));
        assertEquals("HELD", pay(a, mule, 9_000_000).state());
        payments.decide(analyst, db.sql("SELECT id FROM payments WHERE state = 'HELD' AND from_account = ?").param(a)
                .query(UUID.class).single(), false);
    }

    @Test
    void heldMoneyIsReservedAndDecidedOnce() throws Exception {
        long a = account(10_000_000), b = account(0);
        var held = pay(a, b, 9_000_000);
        assertThrows(ApiException.class, () -> pay(a, b, 2_000_000));
        var results = parallel(10, () -> payments.decide(analyst, held.id(), true));
        assertEquals(1, results.stream().filter(r -> r instanceof Payment).count());
        assertEquals(9_000_000, store.account(b).balance());
    }

    Payment external(long from, String beneficiary) {
        return payments.pay(customer, UUID.randomUUID().toString(),
                new PaymentService.Request(from, null, 500, "", beneficiary));
    }

    void driveUntilSettled(UUID id) throws Exception {
        for (int i = 0; i < 80; i++) {
            db.sql("UPDATE payments SET next_attempt_at = now() WHERE state IN ('SENDING','UNKNOWN')").update();
            transfers.drive();
            if (List.of("POSTED", "FAILED").contains(store.payment(id).state())) return;
        }
        fail("never settled: " + store.payment(id).state());
    }

    @Test
    void anOutageLeavesMoneyReservedUntilThereIsAnAnswer() throws Exception {
        long a = account(1000);
        chaos.partner = Chaos.Partner.DOWN;
        var p = external(a, "Asha at Other Bank");
        transfers.drive();
        assertEquals("UNKNOWN", store.payment(p.id()).state());
        assertEquals(500, store.account(a).reserved());
        chaos.partner = Chaos.Partner.HEALTHY;
        driveUntilSettled(p.id());
        assertEquals(500, store.account(a).balance());
    }

    @Test
    void lostRepliesNeverSendMoneyTwice() throws Exception {
        long a = account(10_000);
        chaos.partner = Chaos.Partner.FLAKY;
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) ids.add(external(a, "Payee " + i).id());
        for (UUID id : ids) driveUntilSettled(id);
        assertEquals(6000, store.account(a).balance());
        long received = db.sql("SELECT count(*) FROM partner_transfers WHERE reference IN (:ids)").param("ids", ids)
                .query(Long.class).single();
        assertEquals(8, received);
    }

    @Test
    void aRejectedTransferReleasesTheMoney() throws Exception {
        long a = account(1000);
        var p = external(a, "Closed account");
        driveUntilSettled(p.id());
        assertEquals("FAILED", store.payment(p.id()).state());
        assertEquals(1000, store.account(a).available());
    }

    @Test
    void theDatabaseRefusesToEditHistory() {
        account(100);
        assertThrows(Exception.class, () -> db.sql("UPDATE entries SET amount = 1").update());
        assertThrows(Exception.class, () -> db.sql("DELETE FROM payment_events").update());
    }

    @Test
    void anEditedPaymentRecordIsDetected() {
        long a = account(100), b = account(0);
        var p = pay(a, b, 5);
        db.sql("UPDATE payments SET description = 'changed' WHERE id = ?").param(p.id()).update();
        assertEquals(1, audit.verify().editedPayments());
        db.sql("UPDATE payments SET description = '' WHERE id = ?").param(p.id()).update();
    }

    @Test
    void randomHistoriesKeepTheBooksBalanced() {
        var random = new Random(11);
        long[] ids = {account(5000), account(5000), account(5000)};
        for (int i = 0; i < 300; i++) {
            long from = ids[random.nextInt(3)], to = ids[random.nextInt(3)];
            if (from == to) continue;
            try {
                if (random.nextInt(4) == 0) external(from, "x");
                else pay(from, to, 1 + random.nextInt(900));
            } catch (ApiException expected) {
                assertEquals("insufficient_funds", expected.code);
            }
            if (i % 20 == 0) transfers.drive();
        }
        assertTrue(audit.verify().ok());
    }
}
