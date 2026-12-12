package com.example.money.controller;

import com.example.money.entity.*;
import com.example.money.config.FirebaseConfig;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.example.money.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.*;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.firebase.test-uid=test-user-123",
        "spring.profiles.active=swagger"
})
class TransactionControllerTest {

    @MockitoBean private FirebaseConfig firebaseConfig;
    @Autowired private MockMvc mockMvc;
    @Autowired private TransactionRepository transactionRepository;
    @Autowired private AccountRepository accountRepository;
    @Autowired private BudgetRepository budgetRepository;

    private final String userId = "test-user-123";
    private final ZoneId zoneId = ZoneId.of("America/New_York");
    private final int YEAR = 2026;
    private final int MONTH = 3;

    private Account testAccount;
    private Budget testBudget;

    @BeforeEach
    void setUp() {
        transactionRepository.deleteAll();
        budgetRepository.deleteAll();
        accountRepository.deleteAll();

        // Using Builders for one-liner setup
        testAccount = accountRepository.save(Account.builder()
                .userId(userId).name("Checking").sortOrder(1).build());

        testBudget = budgetRepository.save(Budget.builder()
                .userId(userId).name("Groceries").amount(new BigDecimal("500")).build());
    }

    @Test
    void shouldGetTransactionsForSpecificDay() throws Exception {
        saveDay(5, "Coffee");

        performGet(11) // Query as of March 11
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].description", is("Coffee")));
    }

    @Test
    void shouldExcludeFutureTransactions() throws Exception {
        saveDay(15, "Future Expense");

        performGet(11)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void shouldHandleTimezoneBoundary() throws Exception {
        // 11:00 PM UTC on March 11 is 6:00 PM ET on March 11
        OffsetDateTime lateUtc = LocalDateTime.of(YEAR, MONTH, 11, 23, 0).atZone(ZoneId.of("UTC")).toOffsetDateTime();
        saveTx("Late Night", userId, false, lateUtc, null, null);

        performGet(11).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldHandleMultiMonthSpreads() throws Exception {
        saveSpread(1, "Insurance", 3); // Starts March, lasts 3 months

        performGet(11)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].description", is("Insurance")));
    }

    @Test
    void shouldVerifyRelationshipsInResponse() throws Exception {
        saveDay(5, "Budgeted Item");

        performGet(11)
                .andExpect(jsonPath("$[0].budget.name", is("Groceries")))
                .andExpect(jsonPath("$[0].account.name", is("Checking")));
    }

    @Test
    void shouldReturnErrorWhenHeaderMissing() throws Exception {
        mockMvc.perform(get("/transactions").param("asOf", "2026-03-11"))
                .andExpect(status().isBadRequest());
    }

    // --- HELPERS ---

    private void saveDay(int day, String desc) {
        saveTx(desc, userId, false, LocalDateTime.of(YEAR, MONTH, day, 10, 0).atZone(zoneId).toOffsetDateTime(), null, null);
    }

    private void saveSpread(int day, String desc, int months) {
        LocalDate start = LocalDate.of(YEAR, MONTH, day);
        saveTx(desc, userId, false, start.atStartOfDay(zoneId).toOffsetDateTime(), start, start.plusMonths(months));
    }

    private void saveTx(String desc, String owner, boolean del, OffsetDateTime date, LocalDate s, LocalDate e) {
        transactionRepository.save(Transaction.builder()
                .userId(owner).description(desc).amount(new BigDecimal("-50.00"))
                .date(date).account(testAccount).budget(testBudget)
                .isPaid(true).isDeleted(del).spreadStart(s).spreadEnd(e)
                .build());
    }

    private ResultActions performGet(int asOfDay) throws Exception {
        String dateStr = String.format("%d-%02d-%02d", YEAR, MONTH, asOfDay);
        return mockMvc.perform(get("/transactions")
                .param("asOf", dateStr)
                .header("X-User-Timezone", "America/New_York")
                .contentType(MediaType.APPLICATION_JSON));
    }
}