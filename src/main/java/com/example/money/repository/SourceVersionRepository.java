package com.example.money.repository;

import com.example.money.entity.SourceVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SourceVersionRepository extends JpaRepository<SourceVersion, Long> {
    Optional<SourceVersion> findBySourceIdAndEffectiveDate(Long sourceId, LocalDate effectiveDate);

    @Query("""
            SELECT v FROM SourceVersion v JOIN FETCH v.source s
            WHERE s.userId = :userId AND s.isDeleted = false AND v.effectiveDate <= :asOf
            ORDER BY v.effectiveDate DESC, v.id DESC
            """)
    List<SourceVersion> findVersionsUpTo(@Param("userId") String userId, @Param("asOf") LocalDate asOf);
}
