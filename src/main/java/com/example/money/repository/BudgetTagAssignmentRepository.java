package com.example.money.repository;

import com.example.money.entity.BudgetTagAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface BudgetTagAssignmentRepository extends JpaRepository<BudgetTagAssignment, Long> {
    @Query("select a from BudgetTagAssignment a join fetch a.budget join fetch a.tag where a.budget.userId = :userId and a.tag.userId = :userId and a.tag.isDeleted = false and a.deleted = false")
    List<BudgetTagAssignment> findActiveForUser(@Param("userId") String userId);
    @Query("select a from BudgetTagAssignment a join fetch a.tag where a.budget.id = :budgetId")
    List<BudgetTagAssignment> findAllForBudget(@Param("budgetId") Long budgetId);
    @Query("select a from BudgetTagAssignment a where a.tag.id = :tagId and a.deleted = false")
    List<BudgetTagAssignment> findActiveForTag(@Param("tagId") Long tagId);
}
