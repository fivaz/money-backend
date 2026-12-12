package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {"app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"})
class OverviewTransactionsTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @Test void includesReferenceAndRecurringMatchesWithoutLeakingOtherUsersOrDeletedItems() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Main").build());
        save(account, "test-user-123", "Reference", "2026-02-15T12:00:00Z", LocalDate.parse("2026-01-05"), null, null, false);
        save(account, "test-user-123", "Cash date", "2026-01-20T12:00:00Z", null, null, null, false);
        save(account, "test-user-123", "Recurring", "2025-01-01T12:00:00Z", null, LocalDate.parse("2025-12-01"), LocalDate.parse("2026-02-28"), false);
        save(account, "test-user-123", "Outside", "2026-02-15T12:00:00Z", null, null, null, false);
        save(account, "other-user", "Other user", "2026-01-10T12:00:00Z", null, null, null, false);
        save(account, "test-user-123", "Deleted", "2026-01-10T12:00:00Z", null, null, null, true);
        mvc.perform(get("/transactions/overview").param("from", "2026-01-01").param("through", "2026-01-31").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].description", containsInAnyOrder("Reference", "Cash date", "Recurring")));
        mvc.perform(get("/transactions/overview").param("from", "2026-02-01").param("through", "2026-01-01").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isBadRequest());
    }

    private void save(Account account, String user, String description, String date, LocalDate reference, LocalDate start, LocalDate end, boolean deleted) {
        transactions.save(Transaction.builder().account(account).userId(user).description(description)
                .amount(BigDecimal.valueOf(-100)).date(OffsetDateTime.parse(date)).referenceDate(reference)
                .spreadStart(start).spreadEnd(end).isDeleted(deleted).build());
    }
}
