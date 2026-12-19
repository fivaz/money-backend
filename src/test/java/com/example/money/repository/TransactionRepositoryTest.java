package com.example.money.repository;

import com.example.money.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.TestPropertySource;
import jakarta.persistence.EntityManager;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:testdb;MODE=PostgreSQL",
        "spring.datasource.driverClassName=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
class TransactionRepositoryTest {

    @Autowired private TransactionRepository transactionRepository;
    @Autowired private AccountRepository accountRepository;
    @Autowired private BudgetRepository budgetRepository;
    @Autowired private EntityManager entityManager;

    private final String userId = "test-user-123";
    private final ZoneId zoneId = ZoneId.of("America/New_York");
    private final int YEAR = 2026;
    private final int MONTH = 3; // March

    private Account testAccount;
    private Budget testBudget;

    @BeforeEach
    void setUp() {
        testAccount = accountRepository.save(Account.builder().userId(userId).name("Checking").sortOrder(1).build());
        testBudget = budgetRepository.save(Budget.builder().userId(userId).name("Groceries").amount(BigDecimal.valueOf(500)).build());
    }

    @Test
    void shouldFindTransactionsWithinDateRange() {
        saveDay(5, "In Range");
        saveDay(15, "Future (Out of Range)");

        List<Transaction> results = marchQuery(1, 11);

        assertEquals(1, results.size());
        assertEquals("In Range", results.get(0).getDescription());
    }

    @Test
    void shouldHandleMultiMonthSpreadDates() {
        saveSpread(1, "Quarterly Insurance", 3);

        assertEquals(1, marchQuery(1, 11).size());
    }

    @Test
    void shouldExcludeDeletedAndOtherUsers() {
        saveDay(5, "Other User", "other-user", false);
        saveDay(5, "Deleted", userId, true);

        assertTrue(marchQuery(1, 11).isEmpty());
    }

    @Test
    void shouldReturnInReverseChronologicalOrder() {
        saveDay(1, "Oldest");
        saveDay(10, "Newest");

        List<Transaction> results = marchQuery(1, 11);

        assertEquals("Newest", results.get(0).getDescription());
        assertEquals("Oldest", results.get(1).getDescription());
    }

    @Test
    void budgetQueriesRespectDatePrioritySplitPartsAndPaidStatus() {
        Transaction directReference = budgetTransaction("direct-reference", userId, true, false, true,
                "2026-04-10", "2026-03-12", null, null);
        Transaction directSpread = budgetTransaction("direct-spread", userId, true, false, true,
                "2026-04-10", null, "2026-02-01", "2026-03-01");
        Transaction directDate = budgetTransaction("direct-date", userId, true, false, true,
                "2026-03-31", null, null, null);
        Transaction unpaid = budgetTransaction("unpaid", userId, false, false, true,
                "2026-03-01", null, null, null);
        Transaction split = budgetTransaction("split", userId, true, false, false,
                "2026-04-10", null, null, null);
        addAllocation(split, "2026-03-01");
        addAllocation(split, "2026-03-31");
        Transaction splitSpread = budgetTransaction("split-spread", userId, true, false, false,
                "2026-04-10", null, "2026-02-01", "2026-03-01");
        addAllocation(splitSpread, null);
        Transaction splitDate = budgetTransaction("split-date", userId, true, false, false,
                "2026-03-10", null, null, null);
        addAllocation(splitDate, null);
        Transaction splitReferenceOutside = budgetTransaction("split-reference-outside", userId, true, false, false,
                "2026-03-10", null, "2026-02-01", "2026-03-31");
        addAllocation(splitReferenceOutside, "2026-04-01");
        Transaction both = budgetTransaction("direct-and-split", userId, true, false, true,
                "2026-03-03", null, null, null);
        addAllocation(both, "2026-03-03");
        Transaction splitUnpaid = budgetTransaction("split-unpaid", userId, false, false, false,
                "2026-04-10", null, null, null);
        addAllocation(splitUnpaid, "2026-03-10");
        budgetTransaction("reference-outside", userId, true, false, true,
                "2026-03-10", "2026-04-01", "2026-02-01", "2026-03-31");
        budgetTransaction("exclusive-end", userId, true, false, true,
                "2026-04-01", null, null, null);
        budgetTransaction("deleted", userId, true, true, true, "2026-03-10", null, null, null);
        Transaction otherUser = budgetTransaction("other-user", "other-user", true, false, true,
                "2026-03-10", null, null, null);
        addAllocation(otherUser, "2026-03-10");
        entityManager.flush();
        entityManager.clear();

        LocalDate start = LocalDate.parse("2026-03-01");
        LocalDate end = LocalDate.parse("2026-03-31");
        OffsetDateTime startTime = start.atStartOfDay(zoneId).toOffsetDateTime();
        OffsetDateTime endTime = end.plusDays(1).atStartOfDay(zoneId).toOffsetDateTime();
        Set<Long> expectedPaid = Set.of(directReference.getId(), directSpread.getId(), directDate.getId(),
                split.getId(), splitSpread.getId(), splitDate.getId(), both.getId());
        List<Transaction> paid = transactionRepository.findByBudgetIdAndDateInRange(testBudget.getId(), userId,
                start, end, startTime, endTime);
        assertEquals(expectedPaid, paid.stream().map(Transaction::getId).collect(Collectors.toSet()));
        assertEquals(expectedPaid.size(), paid.size());

        Set<Long> expectedAll = new java.util.HashSet<>(expectedPaid);
        expectedAll.add(unpaid.getId());
        expectedAll.add(splitUnpaid.getId());
        List<Transaction> all = transactionRepository.findByBudgetIdAndUserIdAndDateRange(testBudget.getId(), userId,
                start, end, startTime, endTime);
        assertEquals(expectedAll, all.stream().map(Transaction::getId).collect(Collectors.toSet()));
        assertEquals(expectedAll.size(), all.size());
    }

    private Transaction budgetTransaction(String name, String owner, boolean paid, boolean deleted, boolean direct,
            String date, String reference, String spreadStart, String spreadEnd) {
        Transaction t = new Transaction();
        t.setUserId(owner);
        t.setDescription(name);
        t.setAmount(BigDecimal.valueOf(-100));
        t.setDate(LocalDate.parse(date).atStartOfDay(zoneId).toOffsetDateTime());
        t.setAccount(testAccount);
        t.setBudget(direct ? testBudget : null);
        t.setPaid(paid);
        t.setDeleted(deleted);
        t.setReferenceDate(reference == null ? null : LocalDate.parse(reference));
        t.setSpreadStart(spreadStart == null ? null : LocalDate.parse(spreadStart));
        t.setSpreadEnd(spreadEnd == null ? null : LocalDate.parse(spreadEnd));
        return transactionRepository.save(t);
    }

    private void addAllocation(Transaction transaction, String reference) {
        TransactionBudgetAllocation allocation = new TransactionBudgetAllocation();
        allocation.setTransaction(transaction);
        allocation.setBudget(testBudget);
        allocation.setReferenceDate(reference == null ? null : LocalDate.parse(reference));
        allocation.setAmount(BigDecimal.valueOf(50));
        entityManager.persist(allocation);
    }


    /**
     * Master Method: The single point of truth for creating transactions.
     */
    private void saveTransaction(String desc, String owner, boolean deleted, LocalDateTime dt, LocalDate sStart, LocalDate sEnd) {
        Transaction tx = new Transaction();
        tx.setUserId(owner);
        tx.setDescription(desc);
        tx.setAmount(BigDecimal.valueOf(-50.00));
        tx.setDate(dt.atZone(zoneId).toOffsetDateTime());
        tx.setAccount(testAccount);
        tx.setBudget(testBudget);
        tx.setPaid(true);
        tx.setDeleted(deleted);
        tx.setSpreadStart(sStart);
        tx.setSpreadEnd(sEnd);
        transactionRepository.save(tx);
    }

    // Shorthand for a standard transaction in the fixed March context
    private void saveDay(int day, String desc) {
        saveDay(day, desc, userId, false);
    }

    // Shorthand for security/deletion tests
    private void saveDay(int day, String desc, String owner, boolean deleted) {
        LocalDateTime dt = LocalDateTime.of(YEAR, MONTH, day, 10, 0);
        saveTransaction(desc, owner, deleted, dt, null, null);
    }

    // Shorthand for multi-month spreads
    private void saveSpread(int startDay, String desc, int monthsDuration) {
        LocalDateTime dt = LocalDateTime.of(YEAR, MONTH, startDay, 10, 0);
        LocalDate start = LocalDate.of(YEAR, MONTH, startDay);
        LocalDate end = start.plusMonths(monthsDuration);
        saveTransaction(desc, userId, false, dt, start, end);
    }

    // Range Query helper (Fixed to March 2026)
    private List<Transaction> marchQuery(int startDay, int endDay) {
        LocalDate start = LocalDate.of(YEAR, MONTH, startDay);
        LocalDate end = LocalDate.of(YEAR, MONTH, endDay);
        OffsetDateTime startUTC = start.atStartOfDay(zoneId).toOffsetDateTime();
        OffsetDateTime endUTC = end.atTime(LocalTime.MAX).atZone(zoneId).toOffsetDateTime();

        return transactionRepository.findByUserIdAndDateRange(userId, start, end, startUTC, endUTC);
    }
}
