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
                List.of(part(groceries,9000),part(groceries,3000)),
                List.of(part(groceries,9000),part(household,-3000)),
                List.of(part(groceries,9000.5),part(household,2999.5)))) {
            mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON).content(body(-12000,null,parts))).andExpect(status().isBadRequest());
        }
        mvc.perform(put("/transactions/{id}",id).contentType(MediaType.APPLICATION_JSON)
                .content(body(-12000,null,List.of(part(groceries,9000),part(foreign,3000))))).andExpect(status().isForbidden());
        mvc.perform(get("/budgets/{id}/transactions",groceries.getId()).param("asOf","2026-03-01").header("X-User-Timezone","Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].allocations[0].amount",contains(9000)));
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
