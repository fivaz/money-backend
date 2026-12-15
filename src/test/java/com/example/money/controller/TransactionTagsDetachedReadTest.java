package com.example.money.controller;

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
import java.util.Map;
import java.util.List;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "spring.config.import=optional:file:/nonexistent-money-test.properties",
    "spring.datasource.url=jdbc:h2:mem:transaction-tags-detached;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false",
    "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class TransactionTagsDetachedReadTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AccountRepository accounts;

    @Test void tagIdsSerializeAfterRepositorySessionCloses() throws Exception {
        Account account = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        long tagId = mapper.readTree(mvc.perform(post("/budget-tags").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(Map.of("name", "Trip", "color", "#abcdef"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        long id = mapper.readTree(mvc.perform(post("/transactions").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(Map.of("description", "Trip expense", "amount", -500,
                "date", "2026-02-10T12:00:00Z", "account", Map.of("id", account.getId()), "isPaid", true,
                "tagIds", List.of(tagId)))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(get("/accounts/{id}/transactions", account.getId()).param("asOf", "2026-02-01").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
        mvc.perform(get("/transactions/overview").param("from", "2026-02-01").param("through", "2026-02-28").header("X-User-Timezone", "UTC"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == " + id + ")].tagIds[0]", contains((int) tagId)));
    }
}
