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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {
    "spring.config.import=optional:file:/nonexistent-money-test.properties",
    "spring.datasource.url=jdbc:h2:mem:forecast-consistency;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class ForecastBalanceConsistencyTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @Test void balanceUsesTransactionDateForIncompleteSpreadAndIncludesTheEntireDay() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Savings").build());
        save(account, "2026-01-10T12:00:00Z", "2026-02-10", null, -1000, false);
        save(account, "2026-02-15T12:00:00Z", "2026-01-01", null, -3000, false);
        save(account, "2026-01-15T22:59:59.500Z", null, null, -2000, false);
        // Exactly midnight in Zurich belongs to the following day.
        save(account, "2026-01-15T23:00:00Z", null, null, -4000, false);
        save(account, "2025-11-01T12:00:00Z", "2026-01-12", "2026-03-31", -100, false);
        save(account, "2026-01-13T12:00:00Z", null, null, -500, true);
        balance(account, "2026-01-01", 0);
        balance(account, "2026-01-15", -3100);
        balance(account, "2026-02-20", -10200);
    }

    @Test void transfersAreDebitedFromTheirSourceAndCreditedToTheirDestination() throws Exception {
        Account source = accounts.save(Account.builder().userId("test-user-123").name("Main").build());
        Account destination = accounts.save(Account.builder().userId("test-user-123").name("Bills").build());
        // Legacy data can contain a positive transfer amount; direction is determined by accounts.
        transactions.save(Transaction.builder().account(source).destination(destination).userId("test-user-123")
            .description("Legacy transfer").amount(BigDecimal.valueOf(500))
            .date(OffsetDateTime.parse("2026-01-10T12:00:00Z")).isPaid(true).build());
        balance(source, "2026-01-15", -500);
        balance(destination, "2026-01-15", 500);
    }

    private void save(Account account, String date, String start, String end, int amount, boolean selfTransfer) {
        transactions.save(Transaction.builder().account(account).destination(selfTransfer ? account : null)
            .userId("test-user-123").description("Forecast fixture").amount(BigDecimal.valueOf(amount))
            .date(OffsetDateTime.parse(date)).spreadStart(start == null ? null : LocalDate.parse(start))
            .spreadEnd(end == null ? null : LocalDate.parse(end)).isPaid(true).build());
    }
    private void balance(Account account, String date, int expected) throws Exception {
        String response = mvc.perform(get("/accounts/{id}/balance", account.getId()).param("asOf", date)
            .header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(new BigDecimal(response)).isEqualByComparingTo(BigDecimal.valueOf(expected));
    }
}
