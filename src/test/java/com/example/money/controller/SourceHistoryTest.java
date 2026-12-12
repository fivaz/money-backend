package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Source;
import com.example.money.repository.SourceRepository;
import com.fasterxml.jackson.databind.JsonNode;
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
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {"app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"})
class SourceHistoryTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired SourceRepository sources;

    @Test void datedEditsCarryForwardWithoutOverwritingEarlierOrLaterVersions() throws Exception {
        Long id = create("2026-02-10", "Salary", "wallet", 10000);
        mvc.perform(get("/sources").param("asOf", "2026-02-09")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        update(id, "2026-04-01", "Later salary", "bank", 40000);
        update(id, "2026-02-20", "Mid salary", "home", 20000);
        update(id, "2026-02-20", "Revised salary", "home", 25000);
        assertSource("2026-02-15", "Salary", "wallet", 10000, "2026-02-10");
        assertSource("2026-03-20", "Revised salary", "home", 25000, "2026-02-20");
        assertSource("2026-04-20", "Later salary", "bank", 40000, "2026-04-01");
        mvc.perform(get("/sources/expected-balance").param("asOf", "2026-03-20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", is(25000)));
        mvc.perform(get("/sources/expected-balance").param("asOf", "2026-02-09"))
                .andExpect(status().isOk()).andExpect(content().string("0"));
    }

    @Test void legacyValueRemainsAvailableBeforeFirstDatedEditAndUsersAreIsolated() throws Exception {
        Source legacy = new Source(); legacy.setUserId("test-user-123"); legacy.setName("Legacy"); legacy.setIcon("wallet"); legacy.setBalance(BigDecimal.valueOf(12345));
        sources.saveAndFlush(legacy);
        Source other = new Source(); other.setUserId("someone-else"); other.setName("Other"); other.setIcon("wallet"); other.setBalance(BigDecimal.TEN);
        sources.saveAndFlush(other);
        update(legacy.getId(), "2026-05-10", "Changed", "home", 22222);
        assertSource("2020-01-01", "Legacy", "wallet", 12345, null);
        assertSource("2026-05-10", "Changed", "home", 22222, "2026-05-10");
        mvc.perform(put("/sources/{id}", other.getId()).param("asOf", "2026-05-10").contentType(MediaType.APPLICATION_JSON).content(body("No", "home", 999)))
                .andExpect(status().isForbidden());
    }

    @Test void reorderingVisibleSourcesKeepsFutureSourcesAtTheirPlace() throws Exception {
        long first = create("2026-01-01", "First", "wallet", 100);
        create("2026-12-01", "Future", "wallet", 200);
        long last = create("2026-01-01", "Last", "wallet", 300);
        mvc.perform(put("/sources/reorder").contentType(MediaType.APPLICATION_JSON).content("[{\"id\":" + last + "},{\"id\":" + first + "}]"))
                .andExpect(status().isOk());
        mvc.perform(get("/sources").param("asOf", "2026-12-20")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("Last", "Future", "First")))
                .andExpect(jsonPath("$[*].sortOrder", contains(0, 1, 2)));
    }

    private long create(String asOf, String name, String icon, int amount) throws Exception {
        String response = mvc.perform(post("/sources").param("asOf", asOf).contentType(MediaType.APPLICATION_JSON).content(body(name, icon, amount)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(response);
        return json.get("id").asLong();
    }
    private void update(long id, String asOf, String name, String icon, int amount) throws Exception {
        mvc.perform(put("/sources/{id}", id).param("asOf", asOf).contentType(MediaType.APPLICATION_JSON).content(body(name, icon, amount))).andExpect(status().isOk());
    }
    private String body(String name, String icon, int amount) throws Exception {
        return mapper.writeValueAsString(java.util.Map.of("name", name, "icon", icon, "balance", amount));
    }
    private void assertSource(String asOf, String name, String icon, int amount, String effectiveDate) throws Exception {
        var result = mvc.perform(get("/sources").param("asOf", asOf)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].name", is(name)))
                .andExpect(jsonPath("$[0].icon", is(icon))).andExpect(jsonPath("$[0].balance", is(amount)));
        if (effectiveDate == null) result.andExpect(jsonPath("$[0].effectiveDate").doesNotExist());
        else result.andExpect(jsonPath("$[0].effectiveDate", is(effectiveDate)));
    }
}
