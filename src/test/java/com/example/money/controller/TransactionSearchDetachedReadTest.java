package com.example.money.controller;

import com.example.money.config.FirebaseConfig;
import com.example.money.entity.Account;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "spring.config.import=optional:file:/nonexistent-money-test.properties",
    "spring.datasource.url=jdbc:h2:mem:search-detached;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false",
    "app.firebase.test-uid=test-user-123", "spring.profiles.active=swagger"
})
class TransactionSearchDetachedReadTest {
    @MockitoBean FirebaseConfig firebaseConfig;
    @Autowired MockMvc mvc;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @Test void searchPreservesTransferDestinationAndIncomeSignsAfterSessionCloses() throws Exception {
        Account checking = accounts.save(Account.builder().userId("test-user-123").name("Checking").build());
        Account savings = accounts.save(Account.builder().userId("test-user-123").name("Savings").build());
        Transaction transfer = transactions.save(Transaction.builder().userId("test-user-123")
            .description("Search transfer").account(checking).destination(savings).amount(BigDecimal.valueOf(-1000))
            .date(OffsetDateTime.parse("2026-02-10T12:00:00Z")).isPaid(true).build());
        Transaction income = transactions.save(Transaction.builder().userId("test-user-123")
            .description("Search income").account(checking).amount(BigDecimal.valueOf(2000))
            .date(OffsetDateTime.parse("2026-02-11T12:00:00Z")).isPaid(true).build());
        transactions.save(Transaction.builder().userId("another-user")
            .description("Search private").account(checking).amount(BigDecimal.valueOf(3000))
            .date(OffsetDateTime.parse("2026-02-12T12:00:00Z")).isPaid(true).build());

        mvc.perform(get("/transactions/search").param("query", "Search").param("size", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content", hasSize(2)))
            .andExpect(jsonPath("$.content[?(@.id == " + transfer.getId() + ")].destination.id", contains(savings.getId().intValue())))
            .andExpect(jsonPath("$.content[?(@.id == " + transfer.getId() + ")].amount", contains(closeTo(-1000.0, 0.001))))
            .andExpect(jsonPath("$.content[?(@.id == " + income.getId() + ")].amount", contains(closeTo(2000.0, 0.001))));
        mvc.perform(get("/transactions/search").param("query", "Search").param("size", "1").param("page", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements", is(2)))
            .andExpect(jsonPath("$.totalPages", is(2)))
            .andExpect(jsonPath("$.content[0].id", is(transfer.getId().intValue())))
            .andExpect(jsonPath("$.content[0].destination.id", is(savings.getId().intValue())));
    }
}
