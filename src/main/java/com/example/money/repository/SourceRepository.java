package com.example.money.repository;

import com.example.money.entity.Source;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface SourceRepository extends JpaRepository<Source, Long> {
    @Query("SELECT MAX(item.sortOrder) FROM Source item WHERE item.userId = :userId AND item.isDeleted = false")
    Integer findHighestSortOrder(@Param("userId") String userId);

    List<Source> findByUserIdAndIsDeletedFalseOrderBySortOrderAsc(String userId);

    List<Source> findByUserIdAndIsDeletedFalse(String userId);
}