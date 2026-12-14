package com.example.money.repository;

import com.example.money.entity.BudgetTag;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface BudgetTagRepository extends JpaRepository<BudgetTag, Long> {
    List<BudgetTag> findByUserIdAndIsDeletedFalseOrderByNameAsc(String userId);
    Optional<BudgetTag> findByIdAndUserIdAndIsDeletedFalse(Long id, String userId);
}
