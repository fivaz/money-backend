package com.example.money.service;

import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Upgrade old split allocations without changing their budget month. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class SplitChildMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final TransactionRepository transactions;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Hibernate's schema update does not drop old unique or NOT NULL constraints.
        jdbc.execute("ALTER TABLE transaction_budget_allocation DROP CONSTRAINT IF EXISTS uk_transaction_budget");
        jdbc.execute("ALTER TABLE transaction_budget_allocation ALTER COLUMN budget_id DROP NOT NULL");
        List<Transaction> batch;
        do {
            batch = transactions.findLegacySplitAllocations(PageRequest.of(0, 250));
            for (Transaction transaction : batch) {
                for (TransactionBudgetAllocation part : transaction.getAllocations()) {
                    if (part.getDescription() == null) {
                        part.setDescription(transaction.getDescription() == null ? "" : transaction.getDescription());
                        part.setReferenceDate(transaction.getReferenceDate());
                    }
                }
                transaction.setReferenceDate(null);
            }
            transactions.saveAllAndFlush(batch);
            entityManager.clear();
        } while (!batch.isEmpty());
    }
}
