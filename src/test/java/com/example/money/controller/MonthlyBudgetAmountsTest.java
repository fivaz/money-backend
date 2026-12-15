package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Budget;
import com.example.money.entity.Account;
import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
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
    @Autowired jakarta.persistence.EntityManager entityManager;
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

    @Test void rolloverUsesPaidTransactionsAndCountsEveryRecurringBudgetMonth() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget other = budgets.save(Budget.builder().userId("test-user-123").name("Other").amount(BigDecimal.valueOf(10000)).build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Paid")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-10000))
            .date(OffsetDateTime.parse("2026-01-10T12:00:00Z")).isPaid(true).build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Unpaid")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-20000))
            .date(OffsetDateTime.parse("2026-02-10T12:00:00Z")).isPaid(false).build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Recurring")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-5000))
            .date(OffsetDateTime.parse("2026-01-01T12:00:00Z")).isPaid(true)
            .spreadStart(LocalDate.parse("2026-01-01")).spreadEnd(LocalDate.parse("2026-03-31")).build());
        Transaction split = Transaction.builder().userId("test-user-123").description("Recurring split")
            .account(account).amount(BigDecimal.valueOf(-4000)).date(OffsetDateTime.parse("2026-01-01T12:00:00Z"))
            .isPaid(true).spreadStart(LocalDate.parse("2026-01-01")).spreadEnd(LocalDate.parse("2026-03-31")).build();
        TransactionBudgetAllocation part = new TransactionBudgetAllocation(); part.setTransaction(split); part.setBudget(budget); part.setAmount(BigDecimal.valueOf(3000));
        TransactionBudgetAllocation remainder = new TransactionBudgetAllocation(); remainder.setTransaction(split); remainder.setBudget(other); remainder.setAmount(BigDecimal.valueOf(1000));
        split.getAllocations().add(part); split.getAllocations().add(remainder); transactions.saveAndFlush(split);
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-04-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + budget.getId() + ")].accumulativeAmount", contains(116000)));
    }

    @Test void rolloverUsesTheUsersTimezoneAtTheMonthBoundary() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.saveAndFlush(Transaction.builder().userId("test-user-123").description("March locally")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-1000))
            .date(OffsetDateTime.parse("2026-02-28T23:30:00Z")).isPaid(true).build());
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(100000)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-04-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(149000)));
    }

    @Test void missingDatesUseTheFirstTransactionMonthWhenEnablingRollover() throws Exception {
        budget.setStartAt(null); budget.setEndAt(null); budget.setAccumulative(false); budgets.saveAndFlush(budget);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Unpaid first transaction")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-20000))
            .date(OffsetDateTime.parse("2026-01-10T12:00:00Z")).isPaid(false).build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Paid")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-12000))
            .date(OffsetDateTime.parse("2026-02-10T12:00:00Z")).isPaid(true).build());
        Map<String, Object> input = Map.of("name", "Monthly history", "amount", 50000, "baseAmount", 50000,
            "monthlyAmounts", List.of(), "icon", "home", "isAccumulative", true);
        mvc.perform(put("/budgets/{id}", budget.getId()).param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich")
            .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(input)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.isAccumulative", is(true)))
            .andExpect(jsonPath("$.accumulativeAmount", is(88000)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(88000)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-01-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(0)));
    }

    @Test void missingStartUsesBudgetReferenceDatesForSplitChildren() throws Exception {
        budget.setStartAt(null); budgets.saveAndFlush(budget);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget other = budgets.save(Budget.builder().userId("test-user-123").name("Other").amount(BigDecimal.valueOf(10000)).build());
        Transaction split = Transaction.builder().userId("test-user-123").description("Split")
            .account(account).amount(BigDecimal.valueOf(-4000)).date(OffsetDateTime.parse("2026-03-10T12:00:00Z")).isPaid(true).build();
        TransactionBudgetAllocation first = new TransactionBudgetAllocation(); first.setTransaction(split); first.setBudget(budget); first.setAmount(BigDecimal.valueOf(3000)); first.setReferenceDate(LocalDate.parse("2026-01-20"));
        TransactionBudgetAllocation second = new TransactionBudgetAllocation(); second.setTransaction(split); second.setBudget(other); second.setAmount(BigDecimal.valueOf(1000)); second.setReferenceDate(LocalDate.parse("2025-12-01"));
        split.getAllocations().add(first); split.getAllocations().add(second); transactions.saveAndFlush(split);
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + budget.getId() + ")].accumulativeAmount", contains(97000)));
    }

    @Test void missingStartUsesTheUsersLocalMonthAndNoTransactionsHaveNoRollover() throws Exception {
        budget.setStartAt(null); budgets.saveAndFlush(budget);
        checkMonth("2026-04-01", 50000, 0);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.saveAndFlush(Transaction.builder().userId("test-user-123").description("February locally")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-1000))
            .date(OffsetDateTime.parse("2026-01-31T23:30:00Z")).isPaid(true).build());
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-02-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(0)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(49000)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-02-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(49000)));
    }

    @Test void missingStartUsesTheReferenceMonthAndIgnoresDeletedTransactions() throws Exception {
        budget.setStartAt(null); budgets.saveAndFlush(budget);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.save(Transaction.builder().userId("test-user-123").description("Deleted")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-1000)).isDeleted(true)
            .date(OffsetDateTime.parse("2025-01-10T12:00:00Z")).isPaid(true).build());
        transactions.save(Transaction.builder().userId("other-user").description("Foreign transaction")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-9000))
            .date(OffsetDateTime.parse("2025-01-10T12:00:00Z")).isPaid(true).build());
        transactions.saveAndFlush(Transaction.builder().userId("test-user-123").description("Reference")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-12000)).referenceDate(LocalDate.parse("2026-02-02"))
            .date(OffsetDateTime.parse("2026-01-10T12:00:00Z")).isPaid(true).build());
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-03-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(38000)));
    }

    @Test void missingStartIgnoresRemovedSplitParts() throws Exception {
        budget.setStartAt(null); budgets.saveAndFlush(budget);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget other = budgets.save(Budget.builder().userId("test-user-123").name("Other").amount(BigDecimal.valueOf(10000)).build());
        Transaction split = Transaction.builder().userId("test-user-123").description("Split")
            .account(account).amount(BigDecimal.valueOf(-6000)).date(OffsetDateTime.parse("2026-03-10T12:00:00Z")).isPaid(true).build();
        TransactionBudgetAllocation removed = new TransactionBudgetAllocation(); removed.setTransaction(split); removed.setBudget(budget); removed.setAmount(BigDecimal.valueOf(3000)); removed.setReferenceDate(LocalDate.parse("2026-01-01"));
        TransactionBudgetAllocation kept = new TransactionBudgetAllocation(); kept.setTransaction(split); kept.setBudget(budget); kept.setAmount(BigDecimal.valueOf(2000)); kept.setReferenceDate(LocalDate.parse("2026-03-01"));
        TransactionBudgetAllocation remainder = new TransactionBudgetAllocation(); remainder.setTransaction(split); remainder.setBudget(other); remainder.setAmount(BigDecimal.valueOf(1000));
        split.getAllocations().add(removed); split.getAllocations().add(kept); split.getAllocations().add(remainder); transactions.saveAndFlush(split);
        split.getAllocations().remove(removed); kept.setAmount(BigDecimal.valueOf(5000)); transactions.saveAndFlush(split);
        entityManager.clear();
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-05-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + budget.getId() + ")].accumulativeAmount", contains(closeTo(95000.0, 0.001))));
    }

    @Test void recurringReferenceDatesTakePriorityOverTheSpreadPeriod() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.saveAndFlush(Transaction.builder().userId("test-user-123").description("Reference")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-7000)).date(OffsetDateTime.parse("2026-01-01T12:00:00Z"))
            .referenceDate(LocalDate.parse("2026-02-01")).isPaid(true)
            .spreadStart(LocalDate.parse("2026-01-01")).spreadEnd(LocalDate.parse("2026-03-31")).build());
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-04-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(143000)));
    }

    @Test void missingStartUsesTheRecurringStartMonth() throws Exception {
        budget.setStartAt(null); budgets.saveAndFlush(budget);
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        transactions.saveAndFlush(Transaction.builder().userId("test-user-123").description("Recurring")
            .account(account).budget(budget).amount(BigDecimal.valueOf(-5000)).date(OffsetDateTime.parse("2026-02-10T12:00:00Z"))
            .isPaid(true).spreadStart(LocalDate.parse("2026-01-01")).spreadEnd(LocalDate.parse("2026-03-31")).build());
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-02-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].accumulativeAmount", is(45000)));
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

    @Test void accumulativeFlagCanBeTurnedOffAndBackOnWithoutChangingMonthlyAmounts() throws Exception {
        putAmounts(List.of(change("2026-03-01", 65000)), 50000).andExpect(status().isOk());
        for (boolean enabled : List.of(false, true)) {
            Map<String, Object> input = Map.of("name", "Monthly history", "amount", 65000, "baseAmount", 50000,
                "monthlyAmounts", List.of(change("2026-03-01", 65000)), "icon", "home", "isAccumulative", enabled,
                "startAt", "2026-01-01");
            mvc.perform(put("/budgets/{id}", budget.getId()).param("asOf", "2026-04-01").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(input)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isAccumulative", is(enabled)))
                .andExpect(jsonPath("$.baseAmount", is(50000))).andExpect(jsonPath("$.amount", is(65000)))
                .andExpect(jsonPath("$.monthlyAmounts", hasSize(1)))
                .andExpect(jsonPath("$.accumulativeAmount", is(enabled ? 165000 : 0)));
            mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-04-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].isAccumulative", is(enabled)))
                .andExpect(jsonPath("$[0].accumulativeAmount", is(enabled ? 165000 : 0)));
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
