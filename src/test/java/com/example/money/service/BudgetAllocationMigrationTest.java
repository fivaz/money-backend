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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

@DataJpaTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@Import(BudgetAllocationMigration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BudgetAllocationMigrationTest {
    @Autowired AccountRepository accounts;
    @Autowired BudgetRepository budgets;
    @Autowired TransactionRepository transactions;
    @Autowired BudgetAllocationMigration migration;
    @Autowired PlatformTransactionManager transactionManager;

    @Test void removesMatchingSinglesAndPreservesSplitsAndIsIdempotent() {
        var template = new TransactionTemplate(transactionManager);
        List<Long> ids = template.execute(status -> {
            Account account = accounts.save(Account.builder().userId("migration-user").name("Checking").build());
            Budget a = budgets.save(Budget.builder().userId("migration-user").name("A").build());
            Budget b = budgets.save(Budget.builder().userId("migration-user").name("B").build());
            Transaction single = tx(account, a, -100);
            add(single, a, 100);
            Transaction missingBudget = tx(account, null, -200);
            add(missingBudget, b, 200);
            Transaction split = tx(account, null, -300);
            add(split, a, 100); add(split, b, 200);
            Transaction unbudgeted = tx(account, null, -400);
            return transactions.saveAllAndFlush(List.of(single, missingBudget, split, unbudgeted))
                    .stream().map(Transaction::getId).toList();
        });
        migration.run(null);
        migration.run(null);
        template.executeWithoutResult(status -> {
            Transaction single = transactions.findById(ids.get(0)).orElseThrow();
            assertThat(single.getBudget().getName()).isEqualTo("A");
            assertThat(single.getAmount()).isEqualByComparingTo("-100");
            assertThat(single.getAllocations()).isEmpty();
            Transaction missingBudget = transactions.findById(ids.get(1)).orElseThrow();
            assertThat(missingBudget.getBudget().getName()).isEqualTo("B");
            assertThat(missingBudget.getAllocations()).isEmpty();
            Transaction split = transactions.findById(ids.get(2)).orElseThrow();
            assertThat(split.getBudget()).isNull();
            assertThat(split.getAllocations()).hasSize(2);
            assertThat(transactions.findById(ids.get(3)).orElseThrow().getAllocations()).isEmpty();
        });
    }

    @Test void mismatchRollsBackEarlierBatchesAndKeepsBothValues() {
        var template = new TransactionTemplate(transactionManager);
        List<Long> ids = template.execute(status -> {
            Account account = accounts.save(Account.builder().userId("rollback-user").name("Checking").build());
            Budget budget = budgets.save(Budget.builder().userId("rollback-user").name("A").build());
            Long first = null;
            for (int i = 0; i < 250; i++) {
                Transaction single = tx(account, budget, -100);
                add(single, budget, 100);
                single = transactions.save(single);
                if (first == null) first = single.getId();
            }
            Transaction mismatch = tx(account, budget, -100);
            add(mismatch, budget, 99);
            transactions.saveAndFlush(mismatch);
            return List.of(first, mismatch.getId());
        });
        assertThatThrownBy(() -> migration.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction " + ids.get(1)).hasMessageContaining("No migration changes were committed");
        template.executeWithoutResult(status -> {
            Transaction first = transactions.findById(ids.get(0)).orElseThrow();
            assertThat(first.getAllocations()).hasSize(1);
            assertThat(first.getAllocations().get(0).getAmount()).isEqualByComparingTo("100");
            Transaction mismatch = transactions.findById(ids.get(1)).orElseThrow();
            assertThat(mismatch.getBudget()).isNotNull();
            assertThat(mismatch.getAllocations()).hasSize(1);
            assertThat(mismatch.getAllocations().get(0).getAmount()).isEqualByComparingTo("99");
        });
    }

    @Test void conflictingBudgetIsNotRemoved() {
        var template = new TransactionTemplate(transactionManager);
        Long id = template.execute(status -> {
            Account account = accounts.save(Account.builder().userId("conflict-user").name("Checking").build());
            Budget a = budgets.save(Budget.builder().userId("conflict-user").name("A").build());
            Budget b = budgets.save(Budget.builder().userId("conflict-user").name("B").build());
            Transaction transaction = tx(account, a, -100);
            add(transaction, b, 100);
            return transactions.saveAndFlush(transaction).getId();
        });
        assertThatThrownBy(() -> migration.run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction " + id);
        template.executeWithoutResult(status -> {
            Transaction transaction = transactions.findById(id).orElseThrow();
            assertThat(transaction.getBudget().getName()).isEqualTo("A");
            assertThat(transaction.getAllocations()).singleElement().satisfies(part ->
                    assertThat(part.getBudget().getName()).isEqualTo("B"));
        });
    }

    private Transaction tx(Account account, Budget budget, long amount) {
        return Transaction.builder().userId(account.getUserId()).account(account).budget(budget)
                .amount(BigDecimal.valueOf(amount)).date(OffsetDateTime.parse("2026-01-01T12:00:00Z")).build();
    }
    private void add(Transaction transaction, Budget budget, long amount) {
        TransactionBudgetAllocation part = new TransactionBudgetAllocation();
        part.setTransaction(transaction); part.setBudget(budget); part.setAmount(BigDecimal.valueOf(amount));
        transaction.getAllocations().add(part);
    }
}
