package com.example.money.repository;

import com.example.money.entity.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;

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