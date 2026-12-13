package com.example.money.imports;

import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import static com.example.money.imports.ImportRequests.*;
import static org.assertj.core.api.Assertions.*;

@DataJpaTest
@Import(StatementImportService.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:statement-import-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driverClassName=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.config.import=optional:classpath:missing-test-secrets.properties"
})
@Transactional
class StatementImportServiceTest {
    @Autowired StatementImportService service;
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired TransactionRepository transactions;
    @Autowired EntityManager entityManager;
    private static final String USER = "import-user";
    private static final String HASH = "a".repeat(64);
    private Account account;
    private Budget budget;

    @BeforeEach void setup() {
        account = accounts.save(Account.builder().userId(USER).name("Current").build());
        budget = budgets.save(Budget.builder().userId(USER).name("Food").amount(BigDecimal.TEN).build());
    }
    private Row expense(String ref, Long budgetId) {
        return new Row(ref, LocalDate.parse("2026-07-02"), LocalDate.parse("2026-07-03"), "Shop", 1050L, "CHF", 1050L, "expense", budgetId);
    }
    private Save request(List<Row> rows) { return new Save(HASH, "statement.pdf", account.getId(), rows); }

    @Test void importsOnceAndUndoOnlyTouchesTheBatchThenAllowsReimport() {
        Transaction unrelated = transactions.save(Transaction.builder().userId(USER).account(account).description("Unrelated")
                .amount(BigDecimal.ONE).date(java.time.OffsetDateTime.parse("2026-07-02T12:00:00Z")).isPaid(true).build());
        Row row = expense("123", budget.getId());
        assertThat(service.save(USER, request(List.of(row)), "Europe/Zurich")).isEqualTo(new Result(1, 0));
        assertThat(service.check(USER, new Check(HASH, List.of(new Reference("123", "CHF"))))).containsExactly("CHF:123");
        assertThat(service.save(USER, request(List.of(row)), "Europe/Zurich")).isEqualTo(new Result(0, 1));
        entityManager.flush();
        entityManager.clear();
        Transaction imported = transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn(USER, HASH, List.of("123")).get(0);
        assertThat(imported.getAmount()).isEqualByComparingTo("-1050");
        assertThat(imported.getDate().toLocalDate()).isEqualTo(row.date());
        assertThat(imported.isPaid()).isTrue();
        assertThat(imported.getBudget().getId()).isEqualTo(budget.getId());
        assertThat(imported.getAllocations()).isEmpty();
        Long batch = service.history(USER).get(0).id();
        assertThatThrownBy(() -> service.undo("another-user", batch)).isInstanceOf(ResponseStatusException.class);
        assertThat(service.undo(USER, batch)).isEqualTo(1);
        assertThat(transactions.findById(unrelated.getId()).orElseThrow().isDeleted()).isFalse();
        assertThat(imported.isDeleted()).isTrue();
        assertThat(service.check(USER, new Check(HASH, List.of(new Reference("123", "CHF"))))).isEmpty();
        assertThat(service.save(USER, request(List.of(row)), "Europe/Zurich")).isEqualTo(new Result(1, 0));
    }
    @Test void storesIncomeInIntegerRappenIncludingOneRappen() {
        Row income = new Row("777", LocalDate.parse("2026-07-02"), null, "Refund", 1L, "CHF", 1L, "income", null);
        assertThat(service.save(USER, request(List.of(income)), "UTC")).isEqualTo(new Result(1, 0));
        entityManager.flush();
        entityManager.clear();
        assertThat(transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn(USER, HASH, List.of("777"))
                .get(0).getAmount()).isEqualByComparingTo("1");
    }
    private Row ordered(String reference, LocalDate date, Integer order) {
        return new Row(reference, date, date, "Statement entry " + reference, 100L,
                "CHF", 100L, "expense", null, order);
    }

    private Transaction imported(String reference) {
        return transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn(USER, HASH, List.of(reference)).get(0);
    }

    @Test void preservesStatementOrderWhenImportedInSeveralSelections() {
        LocalDate date = LocalDate.of(2026, 7, 2);
        Row first = ordered("10", date, 0);
        Row second = ordered("11", date, 1);
        Row third = ordered("12", date, 2);
        assertThat(service.save(USER, request(List.of(first, third)), "Europe/Zurich")).isEqualTo(new Result(2, 0));
        assertThat(service.save(USER, request(List.of(second)), "Europe/Zurich")).isEqualTo(new Result(1, 0));
        entityManager.flush(); entityManager.clear();
        var firstTime = imported("10").getDate().toInstant();
        var secondTime = imported("11").getDate().toInstant();
        var thirdTime = imported("12").getDate().toInstant();
        assertThat(Duration.between(secondTime, firstTime)).isEqualTo(Duration.ofMinutes(1));
        assertThat(Duration.between(thirdTime, secondTime)).isEqualTo(Duration.ofMinutes(1));
        assertThat(firstTime.atZone(ZoneId.of("Europe/Zurich")).toLocalDate()).isEqualTo(date);
        assertThat(firstTime.atZone(ZoneId.of("Europe/Zurich")).toLocalTime()).isEqualTo(java.time.LocalTime.of(12, 0));
        assertThat(secondTime.atZone(ZoneId.of("Europe/Zurich")).toLocalTime()).isEqualTo(java.time.LocalTime.of(11, 59));
        assertThat(thirdTime.atZone(ZoneId.of("Europe/Zurich")).toLocalTime()).isEqualTo(java.time.LocalTime.of(11, 58));
    }

    @Test void preservesMinuteSpacingAndDateAcrossDaylightSavingDates() {
        for (LocalDate date : List.of(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25))) {
            String prefix = date.getMonthValue() == 3 ? "30" : "40";
            assertThat(service.save(USER, request(List.of(ordered(prefix + "1", date, 0), ordered(prefix + "2", date, 1))),
                    "Europe/Zurich").imported()).isEqualTo(2);
            var first = imported(prefix + "1").getDate().toInstant();
            var second = imported(prefix + "2").getDate().toInstant();
            assertThat(Duration.between(second, first)).isEqualTo(Duration.ofMinutes(1));
            assertThat(first.atZone(ZoneId.of("Europe/Zurich")).toLocalDate()).isEqualTo(date);
            assertThat(second.atZone(ZoneId.of("Europe/Zurich")).toLocalDate()).isEqualTo(date);
        }
    }

    @Test void finalAvailableMinuteStaysOnTheStatementDate() {
        LocalDate date = LocalDate.of(2026, 7, 2);
        assertThat(service.save(USER, request(List.of(ordered("720", date, 720))), "Europe/Zurich").imported()).isEqualTo(1);
        var timestamp = imported("720").getDate().toInstant().atZone(ZoneId.of("Europe/Zurich"));
        assertThat(timestamp.toLocalDate()).isEqualTo(date);
        assertThat(timestamp.toLocalTime()).isEqualTo(java.time.LocalTime.MIDNIGHT);
    }

    @Test void handlesLegacyClientsAndRejectsInvalidOrAmbiguousPositions() {
        LocalDate date = LocalDate.of(2026, 3, 29);
        Row first = ordered("20", date, null), second = ordered("21", date, null);
        assertThat(service.save(USER, request(List.of(first, second)), "Europe/Zurich").imported()).isEqualTo(2);
        assertThat(Duration.between(imported("21").getDate().toInstant(), imported("20").getDate().toInstant())).isEqualTo(Duration.ofMinutes(1));
        assertThatThrownBy(() -> service.save(USER, request(List.of(ordered("22", date, 721))), "Europe/Zurich"))
                .isInstanceOf(ResponseStatusException.class);
        // On the spring clock change, 02:30 does not exist in Zurich.
        assertThatThrownBy(() -> service.save(USER, request(List.of(ordered("23", date, 570))), "Europe/Zurich"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.save(USER, request(List.of(ordered("24", date, 4), ordered("25", date, 4))), "Europe/Zurich"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsOtherUsersAccountsAndBudgetsBeforeSavingAnyRows() {
        Account other = accounts.save(Account.builder().userId("other").name("Other").build());
        Budget otherBudget = budgets.save(Budget.builder().userId("other").name("Other").amount(BigDecimal.ONE).build());
        assertThatThrownBy(() -> service.save(USER, new Save(HASH, "statement.pdf", other.getId(), List.of(expense("1", null))), "UTC")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.save(USER, request(List.of(expense("1", null), expense("2", otherBudget.getId()))), "UTC")).isInstanceOf(ResponseStatusException.class);
        assertThat(service.history(USER)).isEmpty();
        assertThat(service.check(USER, new Check(HASH, List.of(new Reference("1", "CHF"))))).isEmpty();
    }
    @Test void suggestsOnlyTheCurrentUsersMostRecentBudget() {
        Transaction earlier = Transaction.builder().userId(USER).account(account).budget(budget).description("Shop")
                .amount(BigDecimal.ONE.negate()).date(java.time.OffsetDateTime.parse("2026-07-02T12:00:00Z")).isPaid(true).build();
        transactions.save(earlier);
        Budget otherBudget = budgets.save(Budget.builder().userId("other").name("Private").amount(BigDecimal.ONE).build());
        transactions.save(Transaction.builder().userId("other").account(account).budget(otherBudget).description("Shop")
                .amount(BigDecimal.ONE.negate()).date(java.time.OffsetDateTime.parse("2026-08-02T12:00:00Z")).isPaid(true).build());
        assertThat(service.suggestions(USER, new SuggestionRequest(List.of(" SHOP ", "unknown"))))
                .containsExactly(new Suggestion(0, budget.getId()));
    }
    @Test void validatesCurrenciesAmountsDuplicatesAndBudgetPeriod() {
        Row invalidChf = new Row("1", LocalDate.now(), null, "Shop", 100L, "CHF", 99L, "expense", null);
        Row fx = new Row("2", LocalDate.now(), null, "Foreign shop", 800L, "USD", 1000L, "expense", null);
        assertThatThrownBy(() -> service.save(USER, request(List.of(invalidChf)), "UTC")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.save(USER, request(List.of(fx, fx)), "UTC")).isInstanceOf(ResponseStatusException.class);
        Budget future = budgets.save(Budget.builder().userId(USER).name("Future").amount(BigDecimal.ONE).startAt(LocalDate.parse("2027-01-01")).build());
        assertThatThrownBy(() -> service.save(USER, request(List.of(expense("3", future.getId()))), "UTC")).isInstanceOf(ResponseStatusException.class);
        assertThat(service.save(USER, request(List.of(fx)), "UTC")).isEqualTo(new Result(1, 0));
        assertThat(transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn(USER, HASH, List.of("2")).get(0).getAmount()).isEqualByComparingTo("-800");
    }
}
