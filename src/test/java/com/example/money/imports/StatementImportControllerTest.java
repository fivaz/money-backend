package com.example.money.imports;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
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
import java.util.List;
import java.time.Duration;
import static com.example.money.imports.ImportRequests.*;
import static org.hamcrest.Matchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {"app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"})
class StatementImportControllerTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired TransactionRepository transactions;
    @Autowired StatementImportService service;

    @Test void importsChecksAndUndoesThroughAuthenticatedEndpoints() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        String hash = "b".repeat(64);
        String body = "{\"account\":\"" + hash + "\",\"fileName\":\"sample.pdf\",\"accountId\":" + account.getId() + ",\"rows\":[{\"reference\":\"1234\",\"date\":\"2026-07-02\",\"valueDate\":null,\"description\":\"Shop\",\"amount\":1050,\"sourceCurrency\":\"CHF\",\"originalAmount\":1050,\"kind\":\"expense\",\"budgetId\":null}]}";
        mvc.perform(post("/statement-imports").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/statement-imports").header("X-User-Timezone", "Europe/Zurich").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imported", is(1)));
        mvc.perform(post("/statement-imports/check").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new Check(hash, List.of(new Reference("1234", "CHF"))))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.duplicates[0]", is("CHF:1234")));
        Long batch = service.history("test-user-123").get(0).id();
        mvc.perform(delete("/statement-imports/{id}", batch)).andExpect(status().isOk()).andExpect(jsonPath("$.removed", is(1)));
        mvc.perform(get("/statement-imports")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }
    @Test void acceptsStatementPositionsInTheImportRequest() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        String hash = "c".repeat(64);
        String body = "{\"account\":\"" + hash + "\",\"fileName\":\"sample.pdf\",\"accountId\":" + account.getId() + ",\"rows\":[" +
                "{\"reference\":\"301\",\"date\":\"2026-07-02\",\"description\":\"First\",\"amount\":100,\"sourceCurrency\":\"CHF\",\"originalAmount\":100,\"kind\":\"expense\",\"statementOrder\":0}," +
                "{\"reference\":\"302\",\"date\":\"2026-07-02\",\"description\":\"Later\",\"amount\":100,\"sourceCurrency\":\"CHF\",\"originalAmount\":100,\"kind\":\"expense\",\"statementOrder\":2}]}";
        mvc.perform(post("/statement-imports").header("X-User-Timezone", "Europe/Zurich")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imported", is(2)));
        var first = transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn("test-user-123", hash, List.of("301")).get(0);
        var later = transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn("test-user-123", hash, List.of("302")).get(0);
        assertThat(Duration.between(later.getDate().toInstant(), first.getDate().toInstant())).isEqualTo(Duration.ofMinutes(2));
    }

    @Test void includesBudgetIconsInImportOptions() throws Exception {
        budgets.save(Budget.builder().userId("test-user-123").name("Groceries").icon("ShoppingCart").amount(java.math.BigDecimal.valueOf(10000)).build());
        mvc.perform(get("/statement-imports/budgets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name", is("Groceries")))
                .andExpect(jsonPath("$[0].icon", is("ShoppingCart")));
    }

}
