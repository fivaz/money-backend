package com.example.money.imports;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.repository.AccountRepository;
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
import static com.example.money.imports.ImportRequests.*;
import static org.hamcrest.Matchers.*;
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
}
