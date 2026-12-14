package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Budget;
import com.example.money.entity.BudgetTag;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.BudgetTagRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    "spring.datasource.url=jdbc:h2:mem:budget-tags-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class BudgetTagsTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired BudgetRepository budgets;
    @Autowired BudgetTagRepository tags;

    @Test void sharedTagsCanBeUpdatedRemovedAndRestoredWithoutChangingBudgets() throws Exception {
        Budget first = budget("Food", "test-user-123");
        Budget second = budget("Bills", "test-user-123");
        long id = mapper.readTree(mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "Essentials", "color", "#abcdef"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        update(first, List.of(id)).andExpect(status().isOk());
        update(second, List.of(id)).andExpect(status().isOk());
        mvc.perform(get("/budget-tags")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].budgetIds", containsInAnyOrder(first.getId().intValue(), second.getId().intValue())));
        mvc.perform(put("/budget-tags/{id}", id).contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "Needed", "color", "#123456"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.budgetIds", hasSize(2)));
        update(first, List.of()).andExpect(status().isOk());
        update(first, List.of(id)).andExpect(status().isOk());
        // Legacy clients omitting tagIds must not erase assignments.
        mvc.perform(put("/budgets/{id}", first.getId()).contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "Food", "amount", 100, "icon", "home")))).andExpect(status().isOk());
        mvc.perform(get("/budget-tags")).andExpect(jsonPath("$[0].budgetIds", hasSize(2)));
        mvc.perform(delete("/budget-tags/{id}", id)).andExpect(status().isOk());
        mvc.perform(get("/budget-tags")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/budgets").param("asOf", "2026-12-01").header("X-User-Timezone", "Europe/Zurich"))
            .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test void rejectsForeignDeletedDuplicateAndInvalidTagsAtomically() throws Exception {
        Budget owned = budget("Food", "test-user-123");
        BudgetTag foreign = new BudgetTag(); foreign.setUserId("other-user"); foreign.setName("Private"); foreign.setColor("#abcdef"); tags.saveAndFlush(foreign);
        update(owned, List.of(foreign.getId())).andExpect(status().isBadRequest());
        mvc.perform(put("/budget-tags/{id}", foreign.getId()).contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "Oops", "color", "#abcdef")))).andExpect(status().isNotFound());
        mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "X", "color", "bad"))))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "Fixed", "color", "#abcdef"))))
            .andExpect(status().isCreated());
        mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", " fixed ", "color", "#abcdef"))))
            .andExpect(status().isConflict());
    }
    @Test void historicalBudgetAssignmentsRemainAvailableAfterBudgetDeletion() throws Exception {
        Budget old = budget("Old expense", "test-user-123");
        long tagId = mapper.readTree(mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", "Historic", "color", "#abcdef"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        update(old, List.of(tagId)).andExpect(status().isOk());
        mvc.perform(delete("/budgets/{id}", old.getId())).andExpect(status().isOk());
        mvc.perform(get("/budget-tags")).andExpect(jsonPath("$[0].budgetIds", contains(old.getId().intValue())));
        mvc.perform(delete("/budget-tags/{id}", tagId)).andExpect(status().isOk());
        update(budget("Other", "test-user-123"), List.of(tagId)).andExpect(status().isBadRequest());
    }

    private Budget budget(String name, String user) { return budgets.saveAndFlush(Budget.builder().userId(user).name(name).amount(BigDecimal.valueOf(100)).icon("home").build()); }
    private String json(Object value) throws Exception { return mapper.writeValueAsString(value); }
    private org.springframework.test.web.servlet.ResultActions update(Budget budget, List<Long> ids) throws Exception {
        return mvc.perform(put("/budgets/{id}", budget.getId()).contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("name", budget.getName(), "amount", 100, "icon", "home", "tagIds", ids))));
    }
}
