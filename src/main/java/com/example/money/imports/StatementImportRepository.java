package com.example.money.imports;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface StatementImportRepository extends JpaRepository<StatementImport, Long> {
    List<StatementImport> findTop50ByUserIdAndDeletedFalseOrderByCreatedAtDesc(String userId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<StatementImport> findByIdAndUserIdAndDeletedFalse(Long id, String userId);
}
