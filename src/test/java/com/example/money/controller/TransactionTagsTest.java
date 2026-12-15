package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.BudgetTag;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.BudgetTagRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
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
import java.util.HashMap;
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
    "spring.datasource.url=jdbc:h2:mem:transaction-tags-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class TransactionTagsTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired BudgetTagRepository tags;
    @Autowired EntityManager entityManager;

    @Test void createsEditsAndRemovesTagsAndExposesThemOnAllTransactionViews() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget budget = budgets.save(Budget.builder().userId("test-user-123").name("Food").amount(BigDecimal.valueOf(5000)).build());
        long tagId = newTag("Shared");
        Map<String, Object> body = transaction(account, budget);
        body.put("tagIds", List.of(tagId));
        long id = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.tagIds", contains((int) tagId)))
            .andReturn().getResponse().getContentAsString()).get("id").asLong();
        entityManager.flush(); entityManager.clear();
        mvc.perform(get("/accounts/{id}/transactions", account.getId()).param("asOf", "2026-02-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
        mvc.perform(get("/budgets/{id}/transactions", budget.getId()).param("asOf", "2026-02-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
        mvc.perform(get("/transactions/overview").param("from", "2026-02-01").param("through", "2026-02-28").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
        mvc.perform(get("/budget-tags")).andExpect(jsonPath("$[0].transactionCount", is(1)));
        // Omitted tagIds on an older client must preserve the current selection.
        body.remove("tagIds");
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.tagIds", contains((int) tagId)));
        body.put("tagIds", List.of());
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.tagIds", hasSize(0)));
        body.put("tagIds", List.of(tagId));
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.tagIds", contains((int) tagId)));
        mvc.perform(delete("/budget-tags/{id}", tagId)).andExpect(status().isOk());
        entityManager.flush(); entityManager.clear();
        mvc.perform(get("/transactions/overview").param("from", "2026-02-01").param("through", "2026-02-28").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", empty()));
    }

    @Test void splitTransactionKeepsOneSetOfTagsForAllBudgetViews() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget food = budgets.save(Budget.builder().userId("test-user-123").name("Food").amount(BigDecimal.valueOf(100)).build());
        Budget home = budgets.save(Budget.builder().userId("test-user-123").name("Home").amount(BigDecimal.valueOf(100)).build());
        long tagId = newTag("Shared");
        Map<String, Object> body = transaction(account, food);
        body.remove("budget");
        body.put("tagIds", List.of(tagId));
        body.put("allocations", List.of(
            Map.of("budget", Map.of("id", food.getId()), "amount", 1200, "referenceDate", "2026-02-01"),
            Map.of("budget", Map.of("id", home.getId()), "amount", 800, "referenceDate", "2026-03-01")));
        long id = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.tagIds", contains((int) tagId)))
            .andReturn().getResponse().getContentAsString()).get("id").asLong();
        entityManager.flush(); entityManager.clear();
        mvc.perform(get("/budgets/{id}/transactions", home.getId()).param("asOf", "2026-03-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
        mvc.perform(get("/transactions/search").param("query", "Food"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
    }

    @Test void rejectsAnotherUsersTagAndDuplicateIdsWithoutChangingTheTransaction() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Budget budget = budgets.save(Budget.builder().userId("test-user-123").name("Food").amount(BigDecimal.valueOf(100)).build());
        long owned = newTag("Mine");
        BudgetTag foreign = new BudgetTag(); foreign.setUserId("other-user"); foreign.setName("Private"); foreign.setColor("#abcdef"); tags.saveAndFlush(foreign);
        Map<String, Object> body = transaction(account, budget); body.put("tagIds", List.of(owned));
        long id = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON).content(json(body)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        body.put("tagIds", List.of(foreign.getId()));
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json(body))).andExpect(status().isBadRequest());
        body.put("tagIds", List.of(owned, owned));
        mvc.perform(put("/transactions/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json(body))).andExpect(status().isBadRequest());
        entityManager.clear();
        mvc.perform(get("/transactions/overview").param("from", "2026-02-01").param("through", "2026-02-28").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) owned)));
    }
    private long newTag(String name) throws Exception { return mapper.readTree(mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", name, "color", "#abcdef")))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong(); }
    private Map<String,Object> transaction(Account account, Budget budget) { Map<String,Object> data = new HashMap<>(); data.put("description", "Food"); data.put("amount", -2000); data.put("date", "2026-02-10T12:00:00Z"); data.put("account", Map.of("id", account.getId())); data.put("budget", Map.of("id", budget.getId())); data.put("isPaid", true); return data; }
    private String json(Object value) throws Exception { return mapper.writeValueAsString(value); }
}
