package com.example.money.repository;

import com.example.money.entity.BudgetMonthlyAmount;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.List;

public interface BudgetMonthlyAmountRepository extends JpaRepository<BudgetMonthlyAmount, Long> {
    List<BudgetMonthlyAmount> findByBudgetIdIn(Collection<Long> budgetIds);
    List<BudgetMonthlyAmount> findByBudgetId(Long budgetId);
}
