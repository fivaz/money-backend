package com.example.money.repository;

import com.example.money.entity.Source;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SourceRepository extends JpaRepository<Source, Long> {
    @Query("SELECT MAX(item.sortOrder) FROM Source item WHERE item.userId = :userId AND item.isDeleted = false")
    Integer findHighestSortOrder(@Param("userId") String userId);

    List<Source> findByUserIdAndIsDeletedFalseOrderBySortOrderAsc(String userId);

    List<Source> findByUserIdAndIsDeletedFalse(String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Source s WHERE s.id = :id")
    Optional<Source> findLockedById(@Param("id") Long id);
}