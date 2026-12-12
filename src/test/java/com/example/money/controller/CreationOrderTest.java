package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Budget;
import com.example.money.entity.Account;
import com.example.money.entity.Source;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.SourceRepository;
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

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {"app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"})
class CreationOrderTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired BudgetRepository budgets;
    @Autowired AccountRepository accounts;
    @Autowired SourceRepository sources;

    @Test void newlyCreatedBudgetsRemainAtTheEndAfterReload() throws Exception {
        budgets.save(Budget.builder().userId("test-user-123").name("Existing").sortOrder(0).amount(BigDecimal.TEN).build());
        budgets.save(Budget.builder().userId("test-user-123").name("Inactive").sortOrder(5).amount(BigDecimal.TEN).startAt(LocalDate.of(2030, 1, 1)).build());
        budgets.save(Budget.builder().userId("other-user").name("Other").sortOrder(50).amount(BigDecimal.TEN).build());
        String body = "{\"name\":\"New\",\"amount\":100,\"icon\":\"\",\"sortOrder\":999}";
        mvc.perform(post("/budgets").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sortOrder", is(6)));
        mvc.perform(get("/budgets").param("asOf", "2026-07-01").header("X-User-Timezone", "Europe/Zurich"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name", is("Existing"))).andExpect(jsonPath("$[1].name", is("New")));
    }

    @Test void newlyCreatedSourcesRemainAtTheEndAfterReload() throws Exception {
        Source existing = new Source();
        existing.setUserId("test-user-123"); existing.setName("Existing"); existing.setSortOrder(0); existing.setBalance(BigDecimal.TEN);
        sources.save(existing);
        String body = "{\"name\":\"New\",\"balance\":100,\"icon\":\"\",\"sortOrder\":999}";
        mvc.perform(post("/sources").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sortOrder", is(1)));
        mvc.perform(get("/sources")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name", is("Existing"))).andExpect(jsonPath("$[1].name", is("New")));
    }
    @Test void newlyCreatedAccountsRemainAtTheEndAfterReload() throws Exception {
        accounts.save(Account.builder().userId("test-user-123").name("Existing").sortOrder(10).build());
        accounts.save(Account.builder().userId("other-user").name("Other").sortOrder(100).build());
        String body = "{\"name\":\"New\",\"icon\":\"\",\"sortOrder\":-100}";
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.sortOrder", is(11)));
        mvc.perform(get("/accounts")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name", is("Existing"))).andExpect(jsonPath("$[1].name", is("New")));
    }

}
