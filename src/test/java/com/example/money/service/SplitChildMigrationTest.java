package com.example.money.service;

import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import(SplitChildMigration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SplitChildMigrationTest {
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired TransactionRepository transactions;
    @Autowired SplitChildMigration migration;
    @Autowired PlatformTransactionManager manager;
    @Autowired JdbcTemplate jdbc;

    @Test void upgradesOldConstraintAndKeepsLegacyBudgetDatesWithoutRepeatedBackfill() {
        var template = new TransactionTemplate(manager);
        Long id = template.execute(status -> {
            var account = accounts.save(Account.builder().userId("owner").name("Account").build());
            var one = budgets.save(Budget.builder().userId("owner").name("Food").build());
            var two = budgets.save(Budget.builder().userId("owner").name("Home").build());
            var parent = Transaction.builder().userId("owner").account(account).description("Legacy purchase")
                    .amount(BigDecimal.valueOf(-10000)).date(OffsetDateTime.parse("2026-02-10T12:00:00Z"))
                    .referenceDate(LocalDate.parse("2026-03-15")).build();
            add(parent, one, 6000); add(parent, two, 4000);
            return transactions.saveAndFlush(parent).getId();
        });
        jdbc.execute("ALTER TABLE transaction_budget_allocation ADD CONSTRAINT uk_transaction_budget UNIQUE (transaction_id, budget_id)");
        jdbc.execute("ALTER TABLE transaction_budget_allocation ALTER COLUMN budget_id SET NOT NULL");
        migration.run(null);
        template.executeWithoutResult(status -> {
            Transaction parent = transactions.findById(id).orElseThrow();
            assertThat(parent.getReferenceDate()).isNull();
            assertThat(parent.getAllocations()).hasSize(2).allSatisfy(part -> {
                assertThat(part.getDescription()).isEqualTo("Legacy purchase");
                assertThat(part.getReferenceDate()).isEqualTo(LocalDate.parse("2026-03-15"));
            });
            parent.getAllocations().get(0).setReferenceDate(null);
            add(parent, parent.getAllocations().get(0).getBudget(), 100);
            add(parent, null, 100);
            parent.getAllocations().get(2).setDescription("Same budget");
            parent.getAllocations().get(3).setDescription("No budget");
            transactions.saveAndFlush(parent);
        });
        migration.run(null);
        template.executeWithoutResult(status -> {
            Transaction parent = transactions.findById(id).orElseThrow();
            assertThat(parent.getAllocations()).hasSize(4);
            assertThat(parent.getAllocations().get(0).getReferenceDate()).isNull();
            assertThat(parent.getAllocations().get(1).getReferenceDate()).isEqualTo(LocalDate.parse("2026-03-15"));
            assertThat(parent.getAllocations().get(3).getBudget()).isNull();
        });
    }

    private void add(Transaction parent, Budget budget, long amount) {
        var part = new TransactionBudgetAllocation();
        part.setTransaction(parent); part.setBudget(budget); part.setAmount(BigDecimal.valueOf(amount));
        parent.getAllocations().add(part);
    }
}
