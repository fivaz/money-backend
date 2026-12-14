package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Budget;
import com.example.money.entity.Account;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.TransactionRepository;
import java.time.OffsetDateTime;
import com.example.money.repository.BudgetRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {
    "spring.config.import=optional:file:/nonexistent-money-test.properties",
    "spring.datasource.url=jdbc:h2:mem:monthly-budget-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class MonthlyBudgetAmountsTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired BudgetRepository budgets;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    Budget budget;

    @BeforeEach void setup() {
        budget = budgets.saveAndFlush(Budget.builder().userId("test-user-123").name("Monthly history")
            .amount(BigDecimal.valueOf(50000)).icon("home").isAccumulative(true)
            .startAt(LocalDate.of(2026, 1, 1)).build());
    }

    @Test void preservesTheBaselineAndUsesChangesForRolloverAndBothEndpoints() throws Exception {
        putAmounts(List.of(change("2026-03-01", 65000), change("2026-05-01", 70000)), 50000)
            .andExpect(status().isOk()).andExpect(jsonPath("$.amount", is(65000)))
            .andExpect(jsonPath("$.baseAmount", is(50000))).andExpect(jsonPath("$.monthlyAmounts", hasSize(2)));
        checkMonth("2026-02-01", 50000, 50000);
        checkMonth("2026-03-01", 65000, 100000);
        checkMonth("2026-04-01", 65000, 165000);
        checkMonth("2026-05-01", 70000, 230000);
        mvc.perform(get("/budgets").param("asOf", "2026-05-20").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].amount", is(70000)))
            .andExpect(jsonPath("$[0].baseAmount", is(50000))).andExpect(jsonPath("$[0].monthlyAmounts", hasSize(2)))
            .andExpect(jsonPath("$[0].accumulativeAmount").doesNotExist());
        // Removing a change restores the preceding value; re-adding it reuses the same month safely.
        putAmounts(List.of(change("2026-05-01", 70000)), 50000).andExpect(status().isOk());
        checkMonth("2026-04-01", 50000, 150000);
        putAmounts(List.of(change("2026-03-01", 60000), change("2026-05-01", 70000)), 50000).andExpect(status().isOk());
        checkMonth("2026-04-01", 60000, 160000);
    }

    @Test void rolloverCombinesVariableAmountsWithTransactionsInTheirReferenceMonth() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Food")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-12000))
            .date(OffsetDateTime.parse("2026-02-10T12:00:00Z"))
            .referenceDate(LocalDate.parse("2026-03-01")).isPaid(true).build());
        putAmounts(List.of(change("2026-03-01", 65000)), 50000).andExpect(status().isOk());
        checkMonth("2026-03-01", 65000, 100000);
        checkMonth("2026-04-01", 65000, 153000);
    }

    @Test void rejectsInvalidChangesWithoutAlteringStoredHistory() throws Exception {
        putAmounts(List.of(change("2026-03-01", 65000)), 50000).andExpect(status().isOk());
        for (List<Map<String, Object>> invalid : List.of(
            List.of(change("2026-03-10", 10)),
            List.of(change("2026-03-01", -1)),
            List.of(change("2026-03-01", 1.5)),
            List.of(change("2026-03-01", 10), change("2026-03-01", 20)))) {
            putAmounts(invalid, 50000).andExpect(status().isBadRequest());
            checkMonth("2026-04-01", 65000, 165000);
        }
    }

    @Test void oldClientsDoNotEraseTheScheduleAndOtherUsersCannotChangeIt() throws Exception {
        putAmounts(List.of(change("2026-03-01", 65000)), 50000).andExpect(status().isOk());
        Map<String, Object> legacy = Map.of("name", "Monthly history", "amount", 50000, "icon", "home", "isAccumulative", true, "startAt", "2026-01-01");
        mvc.perform(put("/budgets/{id}", budget.getId()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(legacy)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.monthlyAmounts", hasSize(1)));
        Map<String, Object> outdated = new java.util.HashMap<>(legacy);
        outdated.put("amount", 65000);
        mvc.perform(put("/budgets/{id}", budget.getId()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(outdated)))
            .andExpect(status().isConflict());
        checkMonth("2026-02-01", 50000, 50000);
        Budget foreign = budgets.saveAndFlush(Budget.builder().userId("other-user").name("Private").amount(BigDecimal.TEN).build());
        mvc.perform(put("/budgets/{id}", foreign.getId()).contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(legacy))).andExpect(status().isForbidden());
    }

    private void checkMonth(String month, int amount, int carry) throws Exception {
        mvc.perform(get("/budgets/with-carry-over").param("asOf", month)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].amount", is(amount))).andExpect(jsonPath("$[0].accumulativeAmount", is(carry)));
    }
    private Map<String,Object> change(String month, Number amount) { return Map.of("effectiveMonth", month, "amount", amount); }
    private org.springframework.test.web.servlet.ResultActions putAmounts(List<Map<String,Object>> changes, int base) throws Exception {
        return mvc.perform(put("/budgets/{id}", budget.getId()).param("asOf", "2026-04-01").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(Map.of("name", "Monthly history", "amount", 65000, "baseAmount", base,
                "monthlyAmounts", changes, "icon", "home", "isAccumulative", true, "startAt", "2026-01-01"))));
    }
}
