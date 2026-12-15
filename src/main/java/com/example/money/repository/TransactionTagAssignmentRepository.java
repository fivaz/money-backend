package com.example.money.repository;

import com.example.money.entity.TransactionTagAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface TransactionTagAssignmentRepository extends JpaRepository<TransactionTagAssignment, Long> {
    @Query("select a from TransactionTagAssignment a where a.tag.id = :tagId and a.deleted = false")
    List<TransactionTagAssignment> findActiveForTag(@Param("tagId") Long tagId);
    @Query("select a.tag.id, count(a.id) from TransactionTagAssignment a where a.transaction.userId = :userId and a.transaction.isDeleted = false and a.tag.userId = :userId and a.tag.isDeleted = false and a.deleted = false group by a.tag.id")
    List<Object[]> countActiveByTagForUser(@Param("userId") String userId);
}
