package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import static org.hamcrest.Matchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {"app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"})
class SplitTransactionsTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired TransactionRepository transactions;
    Account account; Budget groceries; Budget household; Budget foreign;

    @BeforeEach void setup() {
        account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        groceries = budgets.save(Budget.builder().userId("test-user-123").name("Groceries split test").icon("shopping-cart").amount(BigDecimal.valueOf(50000)).isAccumulative(true).startAt(LocalDate.parse("2026-01-01")).build());
        household = budgets.save(Budget.builder().userId("test-user-123").name("Household split test").icon("home").amount(BigDecimal.valueOf(30000)).build());
        foreign = budgets.save(Budget.builder().userId("another-user").name("Private").amount(BigDecimal.TEN).build());
    }

    @Test void splitIsOneTransactionButAppearsInBothBudgetsAndSurvivesEditing() throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries,9000), part(household,3000)))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.amount", is(-12000)))
                .andExpect(jsonPath("$.allocations", hasSize(2))).andReturn().getResponse().getContentAsString());
        long id = created.get("id").asLong();
        mvc.perform(get("/transactions/search").param("query", "Household split test"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[?(@.id == " + id + ")]", hasSize(1)));
        mvc.perform(get("/accounts/{id}/transactions",account.getId()).param("asOf","2026-02-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].amount", contains(-12000)))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].allocations[0].amount", contains(9000)));
        for (Budget budget : List.of(groceries, household)) mvc.perform(get("/budgets/{id}/transactions",budget.getId())
                        .param("asOf","2026-03-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")]", hasSize(1)));
        mvc.perform(get("/calculate-budgeted-spent").param("asOf","2026-03-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", closeTo(-12000.0, 0.001)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf","2026-04-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + groceries.getId() + ")].accumulativeAmount", contains(141000)));
        mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON)
                        .content(body(-12000,null,List.of(part(groceries,7000),part(household,5000)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allocations[0].amount", is(7000)));
        mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON)
                        .content(body(-12000,groceries,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.budget.id", is(groceries.getId().intValue())))
                .andExpect(jsonPath("$.allocations",hasSize(0)));
    }

    @Test void rejectsInvalidSplitsAndPreservesPreviousValueOnFailure() throws Exception {
        long id=mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000,null,List.of(part(groceries,9000),part(household,3000)))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        for (List<Map<String,Object>> parts : List.of(
                List.of(part(groceries,9000),part(household,2000)),
                List.of(part(groceries,9000),part(household,-3000)),
                List.of(part(groceries,9000.5),part(household,2999.5)))) {
            mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON).content(body(-12000,null,parts))).andExpect(status().isBadRequest());
        }
        mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000,null,List.of(part(groceries,9000),part(foreign,3000))))).andExpect(status().isForbidden());
        mvc.perform(get("/budgets/{id}/transactions",groceries.getId()).param("asOf","2026-03-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].allocations[0].amount",contains(9000)));
    }

    @Test void sameBudgetDifferentMonthsAndUnbudgetedPartsKeepOneAccountTransaction() throws Exception {
        var jan = new java.util.HashMap<>(part(groceries, 5000)); jan.put("referenceDate", "2026-01-20"); jan.put("description", "January groceries");
        var mar = new java.util.HashMap<>(part(groceries, 4000)); mar.put("referenceDate", "2026-03-15"); mar.put("description", "March groceries");
        var other = new java.util.HashMap<String,Object>(); other.put("budget", null); other.put("amount", 3000); other.put("description", "Unbudgeted part"); other.put("referenceDate", "2026-03-20");
        JsonNode created = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(jan, mar, other))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.allocations", hasSize(3)))
                .andReturn().getResponse().getContentAsString());
        long id = created.get("id").asLong();
        mvc.perform(get("/accounts/{id}/transactions", account.getId()).param("asOf", "2026-02-01").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")]", hasSize(1)));
        mvc.perform(get("/accounts/{id}/balance", account.getId()).param("asOf", "2026-02-28").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", is(-12000)));
        for (String month : List.of("2026-01-01", "2026-03-01"))
            mvc.perform(get("/budgets/{id}/transactions", groceries.getId()).param("asOf", month).header("X-User-Timezone", "Europe/Zurich"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].allocations", hasSize(1)));
        mvc.perform(get("/budgets/{id}/transactions", groceries.getId()).param("asOf", "2026-02-01").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")]", hasSize(0)));
        mvc.perform(get("/calculate-budgeted-spent").param("asOf", "2026-03-01").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", closeTo(-4000.0, 0.001)));
        mvc.perform(get("/budgets/with-carry-over").param("asOf", "2026-04-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + groceries.getId() + ")].accumulativeAmount", contains(141000)));
        mvc.perform(get("/transactions/search").param("query", "March groceries"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[?(@.id == " + id + ")]", hasSize(1)));
        mvc.perform(get("/transactions/overview").param("from", "2026-03-01").param("through", "2026-03-31").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")]", hasSize(1)));
    }

    @Test void editingChildrenRetainsTheirIdentityAndSoftDeletesRemovedParts() throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries,5000), part(groceries,4000), part(household,3000)))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        long id = created.get("id").asLong(), first = created.get("allocations").get(0).get("id").asLong(),
                second = created.get("allocations").get(1).get("id").asLong(), removed = created.get("allocations").get(2).get("id").asLong();
        var firstPart = new java.util.HashMap<>(part(groceries,7000)); firstPart.put("id",first); firstPart.put("description","First edited"); firstPart.put("referenceDate","2026-01-10");
        var secondPart = new java.util.HashMap<>(part(groceries,5000)); secondPart.put("id",second); secondPart.put("description","Second edited"); secondPart.put("referenceDate","2026-03-10");
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body(-12000,null,List.of(firstPart,secondPart))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allocations",hasSize(2)))
                .andExpect(jsonPath("$.allocations[0].id",is((int)first)))
                .andExpect(jsonPath("$.allocations[1].id",is((int)second)));
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM transaction_budget_allocation WHERE id = ?", Boolean.class, removed)).isTrue();
        mvc.perform(get("/budgets/{id}/transactions",groceries.getId()).param("asOf","2026-03-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].allocations",hasSize(1)));
    }

    @Test void deletedBudgetsCanOnlyRemainOnTheirExistingTransaction() throws Exception {
        long id = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries, 9000), part(household, 3000)))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        household.setDeleted(true);
        budgets.saveAndFlush(household);
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries, 8000), part(household, 4000)))))
                .andExpect(status().isOk());
        mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries, 8000), part(household, 4000)))))
                .andExpect(status().isForbidden());
    }

    @Test void singleBudgetAndLegacySingleAllocationRequestsDoNotStoreAllocations() throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, groceries, null)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.allocations", hasSize(0)))
                .andReturn().getResponse().getContentAsString());
        long id = created.get("id").asLong();
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(household, 12000)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.budget.id", is(household.getId().intValue())))
                .andExpect(jsonPath("$.allocations", hasSize(0)));
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, List.of(part(groceries, 9000), part(household, 3000)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.budget").doesNotExist())
                .andExpect(jsonPath("$.allocations", hasSize(2)));
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000, null, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.budget").doesNotExist())
                .andExpect(jsonPath("$.allocations", hasSize(0)));
    }

    private Map<String,Object> part(Budget budget, Number amount) { return Map.of("budget",Map.of("id",budget.getId()),"amount",amount); }
    private String body(int amount, Budget budget, List<Map<String,Object>> parts) throws Exception {
        Map<String,Object> body = new java.util.HashMap<>();
        body.put("description","Migros split test");body.put("amount",amount);body.put("date","2026-02-10T12:00:00Z");
        body.put("referenceDate","2026-03-15");body.put("account",Map.of("id",account.getId()));body.put("isPaid",true);
        if (budget != null) body.put("budget",Map.of("id",budget.getId()));
        if (parts != null) body.put("allocations",parts);
        return mapper.writeValueAsString(body);
    }
}
