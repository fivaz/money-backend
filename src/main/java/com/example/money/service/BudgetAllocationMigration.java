package com.example.money.service;

import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Remove redundant single-budget allocations only when they agree with the transaction. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BudgetAllocationMigration implements ApplicationRunner {
    private final TransactionRepository transactions;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        long afterId = 0;
        int converted = 0;
        List<Transaction> batch;
        do {
            batch = transactions.findWithAllocationsAfterId(afterId, PageRequest.of(0, 250));
            for (Transaction transaction : batch) {
                afterId = transaction.getId();
                List<TransactionBudgetAllocation> allocations = transaction.getAllocations();
                if (allocations.size() > 1) {
                    if (transaction.getBudget() != null) {
                        throw mismatch(transaction, "split also has a single-budget reference");
                    }
                    continue;
                }
                TransactionBudgetAllocation allocation = allocations.get(0);
                if (allocation.getBudget() == null || !transaction.getUserId().equals(allocation.getBudget().getUserId()) ||
                        allocation.getAmount().compareTo(transaction.getAmount().abs()) != 0 ||
                        (transaction.getBudget() != null &&
                                !transaction.getBudget().getId().equals(allocation.getBudget().getId()))) {
                    throw mismatch(transaction, "single allocation does not match its budget or amount");
                }
                // An older client may have written a single allocation without a budget reference.
                if (transaction.getBudget() == null) transaction.setBudget(allocation.getBudget());
                allocations.clear();
                converted++;
            }
            transactions.saveAllAndFlush(batch);
            entityManager.clear();
        } while (!batch.isEmpty());
        if (converted > 0) log.info("Converted {} redundant single-budget allocations", converted);
    }

    private IllegalStateException mismatch(Transaction transaction, String reason) {
        return new IllegalStateException("Budget allocation migration stopped for transaction " +
                transaction.getId() + ": " + reason + ". No migration changes were committed.");
    }
}
