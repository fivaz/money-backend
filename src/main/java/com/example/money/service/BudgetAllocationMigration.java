package com.example.money.service;

import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Copy existing single-budget assignments to the allocation table, without deleting legacy data. */
@Component
@RequiredArgsConstructor
public class BudgetAllocationMigration implements ApplicationRunner {
    private final TransactionRepository transactions;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<Transaction> batch;
        do {
            batch = transactions.findLegacyBudgetedWithoutAllocation(PageRequest.of(0, 250));
            for (Transaction transaction : batch) {
                TransactionBudgetAllocation allocation = new TransactionBudgetAllocation();
                allocation.setTransaction(transaction);
                allocation.setBudget(transaction.getBudget());
                allocation.setAmount(transaction.getAmount().abs());
                transaction.getAllocations().add(allocation);
            }
            transactions.saveAllAndFlush(batch);
            entityManager.clear();
        } while (!batch.isEmpty());
    }
}
