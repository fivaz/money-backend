package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "spring.config.import=optional:file:/nonexistent-money-test.properties",
    "spring.datasource.url=jdbc:h2:mem:rollover-detached;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false",
    "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class RolloverDetachedReadTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired TransactionRepository transactions;

    @Test void inferredStartAndSplitAmountsWorkOutsideARepositorySession() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget budget = budgets.save(Budget.builder().userId("test-user-123").name("Food")
            .amount(BigDecimal.valueOf(50000)).isAccumulative(true).build());
        Budget other = budgets.save(Budget.builder().userId("test-user-123").name("Other").amount(BigDecimal.TEN).build());
        Transaction split = Transaction.builder().userId("test-user-123").description("Split").account(account)
            .amount(BigDecimal.valueOf(-1000)).date(OffsetDateTime.parse("2026-02-10T12:00:00Z")).isPaid(true).build();
        TransactionBudgetAllocation first = new TransactionBudgetAllocation(); first.setTransaction(split); first.setBudget(budget);
        first.setAmount(BigDecimal.valueOf(600)); first.setReferenceDate(LocalDate.parse("2026-01-15"));
        TransactionBudgetAllocation second = new TransactionBudgetAllocation(); second.setTransaction(split); second.setBudget(other);
        second.setAmount(BigDecimal.valueOf(400)); second.setReferenceDate(LocalDate.parse("2026-02-15"));
        split.getAllocations().add(first); split.getAllocations().add(second); transactions.saveAndFlush(split);
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.id == " + budget.getId() + ")].accumulativeAmount", contains(closeTo(99400.0, 0.001))));
    }
}
