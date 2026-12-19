package com.example.money.repository;

import com.example.money.dto.MonthlyExpenseSummary;
import com.example.money.entity.Transaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Transaction> findByUserIdAndSourceAccountHashAndSourceReferenceIn(
            String userId, String sourceAccountHash, List<String> references);

    @Query("""
            SELECT t FROM Transaction t JOIN FETCH t.budget b
            WHERE t.userId = :userId AND t.isDeleted = false AND b.isDeleted = false
              AND LOWER(TRIM(t.description)) IN :names
            ORDER BY t.date DESC, t.id DESC
            """)
    List<Transaction> findBudgetSuggestions(@Param("userId") String userId, @Param("names") List<String> names);

    @Query("""
            SELECT t FROM Transaction t
            WHERE t.id > :afterId
              AND EXISTS (SELECT a.id FROM TransactionBudgetAllocation a WHERE a.transaction = t)
              AND (t.budget IS NOT NULL OR
                   (SELECT COUNT(a.id) FROM TransactionBudgetAllocation a WHERE a.transaction = t) = 1)
            ORDER BY t.id
            """)
    List<Transaction> findWithAllocationsAfterId(@Param("afterId") Long afterId, Pageable page);

    @Query("""
            SELECT t FROM Transaction t
            WHERE t.budget IS NULL
              AND (SELECT COUNT(a.id) FROM TransactionBudgetAllocation a WHERE a.transaction = t) > 1
              AND EXISTS (SELECT a.id FROM TransactionBudgetAllocation a WHERE a.transaction = t AND a.description IS NULL)
            ORDER BY t.id
            """)
    List<Transaction> findLegacySplitAllocations(Pageable page);

    List<Transaction> findByUserIdAndStatementImportId(String userId, Long statementImportId);

    // Retrieve both cash-date and budget-reference matches, including recurring transactions.
    @Query("""
            SELECT t FROM Transaction t
            JOIN FETCH t.account
            LEFT JOIN FETCH t.destination
            LEFT JOIN FETCH t.budget
            WHERE t.userId = :userId AND t.isDeleted = false
              AND (
                  (t.date >= :startTime AND t.date < :endTime)
                  OR (t.referenceDate >= :startDate AND t.referenceDate < :endDate)
                  OR EXISTS (SELECT a.id FROM TransactionBudgetAllocation a WHERE a.transaction = t
                             AND a.referenceDate >= :startDate AND a.referenceDate < :endDate)
                  OR (t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                      AND t.spreadStart < :endDate AND t.spreadEnd >= :startDate)
              )
            """)
    List<Transaction> findForOverview(@Param("userId") String userId,
            @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
            @Param("startTime") OffsetDateTime startTime, @Param("endTime") OffsetDateTime endTime);

    //    find transactions of an account in a given month (based on spread -> date)
    @Query("""
                SELECT t FROM Transaction t
                JOIN FETCH t.account
                LEFT JOIN FETCH t.destination
                LEFT JOIN FETCH t.budget
                WHERE (t.account.id = :accountId OR t.destination.id = :accountId)
                  AND t.userId = :userId
                  AND t.isDeleted = false
                  AND (
                      (t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                          AND t.spreadStart <= :endOfMonthDate
                          AND t.spreadEnd >= :startOfMonthDate
                      )
                      OR
                      (
                          (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                          AND t.date >= :startOfMonthDateTime
                          AND t.date < :endOfMonthDateTime
                      )
                  )
            """)
    List<Transaction> findByAccountIdOrDestinationIdAndUserIdAndDateRange(
            @Param("accountId") Long accountId,
            @Param("userId") String userId,
            @Param("startOfMonthDate") LocalDate startOfMonthDate,
            @Param("endOfMonthDate") LocalDate endOfMonthDate,
            @Param("startOfMonthDateTime") OffsetDateTime startOfMonthDateTime,
            @Param("endOfMonthDateTime") OffsetDateTime endOfMonthDateTime
    );

    // Return the full parent so any displayed child can open the complete edit form.
    @Query("""
        SELECT t FROM Transaction t
        JOIN FETCH t.account LEFT JOIN FETCH t.destination LEFT JOIN FETCH t.budget
        WHERE t.userId = :userId AND t.isDeleted = false AND t.budget.id = :budgetId AND (
             (t.referenceDate IS NOT NULL AND t.referenceDate BETWEEN :startOfMonthDate AND :endOfMonthDate)
             OR (t.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                 AND t.spreadStart <= :endOfMonthDate AND t.spreadEnd >= :startOfMonthDate)
             OR (t.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                 AND t.date >= :startOfMonthDateTime AND t.date < :endOfMonthDateTime)
        )
        """)
    List<Transaction> findDirectByBudgetIdAndUserIdAndDateRange(
        @Param("budgetId") Long budgetId, @Param("userId") String userId,
        @Param("startOfMonthDate") LocalDate startOfMonthDate, @Param("endOfMonthDate") LocalDate endOfMonthDate,
        @Param("startOfMonthDateTime") OffsetDateTime startOfMonthDateTime, @Param("endOfMonthDateTime") OffsetDateTime endOfMonthDateTime);

    @Query("""
        SELECT DISTINCT t FROM TransactionBudgetAllocation a JOIN a.transaction t
        JOIN FETCH t.account LEFT JOIN FETCH t.destination LEFT JOIN FETCH t.budget
        WHERE t.userId = :userId AND t.isDeleted = false AND a.budget.id = :budgetId AND (
             (a.referenceDate IS NOT NULL AND a.referenceDate BETWEEN :startOfMonthDate AND :endOfMonthDate)
             OR (a.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                 AND t.spreadStart <= :endOfMonthDate AND t.spreadEnd >= :startOfMonthDate)
             OR (a.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                 AND t.date >= :startOfMonthDateTime AND t.date < :endOfMonthDateTime)
        )
        """)
    List<Transaction> findSplitByBudgetIdAndUserIdAndDateRange(
        @Param("budgetId") Long budgetId, @Param("userId") String userId,
        @Param("startOfMonthDate") LocalDate startOfMonthDate, @Param("endOfMonthDate") LocalDate endOfMonthDate,
        @Param("startOfMonthDateTime") OffsetDateTime startOfMonthDateTime, @Param("endOfMonthDateTime") OffsetDateTime endOfMonthDateTime);

    @Transactional(readOnly = true)
    default List<Transaction> findByBudgetIdAndUserIdAndDateRange(Long budgetId, String userId,
            LocalDate startOfMonthDate, LocalDate endOfMonthDate, OffsetDateTime startOfMonthDateTime,
            OffsetDateTime endOfMonthDateTime) {
        Map<Long, Transaction> results = new LinkedHashMap<>();
        findDirectByBudgetIdAndUserIdAndDateRange(budgetId, userId, startOfMonthDate, endOfMonthDate,
                startOfMonthDateTime, endOfMonthDateTime).forEach(t -> results.put(t.getId(), t));
        findSplitByBudgetIdAndUserIdAndDateRange(budgetId, userId, startOfMonthDate, endOfMonthDate,
                startOfMonthDateTime, endOfMonthDateTime).forEach(t -> results.putIfAbsent(t.getId(), t));
        return List.copyOf(results.values());
    }

    //    find transactions of an account from the beginning up to a given date (based on 1o spread 2o date)
    @Query("""
                SELECT t FROM Transaction t
                JOIN FETCH t.account
                LEFT JOIN FETCH t.destination
                LEFT JOIN FETCH t.budget
                WHERE (t.account.id = :accountId OR t.destination.id = :accountId)
                  AND t.userId = :userId
                  AND t.isPaid = true
                  AND t.isDeleted = false
                  AND (
                      (t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL AND t.spreadStart <= :endOfMonthDate)
                      OR
                      ((t.spreadStart IS NULL OR t.spreadEnd IS NULL) AND t.date < :endExclusiveTime)
                  )
            """)
    List<Transaction> findUpToMonthAndYearPaidTransactions(
            @Param("accountId") Long accountId,
            @Param("userId") String userId,
            @Param("endExclusiveTime") OffsetDateTime endExclusiveTime,
            @Param("endOfMonthDate") LocalDate endOfMonthDate
    );

    //    search by description or budget name
    @Query("""
            SELECT t FROM Transaction t
            LEFT JOIN FETCH t.budget
            LEFT JOIN FETCH t.account
            LEFT JOIN FETCH t.destination
            WHERE t.userId = :userId
              AND t.isDeleted = false
              AND (
                :query IS NULL OR
                :query = '' OR
                LOWER(t.description) LIKE LOWER(CONCAT('%', :query, '%')) OR
                (t.budget IS NOT NULL AND LOWER(t.budget.name) LIKE LOWER(CONCAT('%', :query, '%'))) OR
                EXISTS (SELECT a.id FROM TransactionBudgetAllocation a LEFT JOIN a.budget childBudget WHERE a.transaction = t AND
                    (LOWER(childBudget.name) LIKE LOWER(CONCAT('%', :query, '%')) OR LOWER(a.description) LIKE LOWER(CONCAT('%', :query, '%'))))
              )
            ORDER BY t.date DESC, t.id DESC
            """)
    Page<Transaction> searchByDescriptionOrBudgetName(
            @Param("userId") String userId,
            @Param("query") String query,
            Pageable pageable
    );

    // sum of paid transactions up to a certain date
    @Query("""
    SELECT COALESCE(SUM(t.amount), 0)
    FROM Transaction t
    JOIN t.account a
    WHERE t.userId = :userId
      AND t.isDeleted = false
      AND t.destination IS NULL
      AND a.isDeleted = false
      AND t.isPaid = true
      AND t.date < :cutoffDate
""")
    BigDecimal calculatePaidBalance(
            @Param("userId") String userId,
            @Param("cutoffDate") OffsetDateTime cutoffDate
    );


    // sum of unpaid transactions
    @Query("""
                SELECT COALESCE(SUM(t.amount), 0)
                FROM Transaction t
                JOIN t.account a
                WHERE t.userId = :userId
                  AND t.isDeleted = false
                  AND t.destination IS NULL
                  AND a.isDeleted = false
                  AND t.isPaid = false
            """)
    BigDecimal calculateUnpaidBalance(@Param("userId") String userId);

    // Single-budget amounts and split allocations are summed independently to avoid double-counting.
    @Query("""
        SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
        WHERE t.userId = :userId AND t.isDeleted = false AND t.isPaid = true AND t.budget IS NOT NULL AND (
          (t.referenceDate IS NOT NULL AND t.referenceDate BETWEEN :startDate AND :endDate)
          OR (t.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
              AND t.spreadStart <= :endDate AND t.spreadEnd >= :startDate)
          OR (t.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
              AND t.date BETWEEN :startDateTime AND :endDateTime))
        """)
    BigDecimal calculateBudgetedAmountInDateRange(@Param("userId") String userId,
        @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
        @Param("startDateTime") OffsetDateTime startDateTime, @Param("endDateTime") OffsetDateTime endDateTime);

    @Query("""
        SELECT COALESCE(SUM(CASE WHEN t.amount < 0 THEN -a.amount ELSE a.amount END), 0)
        FROM TransactionBudgetAllocation a JOIN a.transaction t
        WHERE t.userId = :userId AND t.isDeleted = false AND t.isPaid = true AND a.budget IS NOT NULL AND (
          (a.referenceDate IS NOT NULL AND a.referenceDate BETWEEN :startDate AND :endDate)
          OR (a.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
              AND t.spreadStart <= :endDate AND t.spreadEnd >= :startDate)
          OR (a.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
              AND t.date BETWEEN :startDateTime AND :endDateTime))
        """)
    BigDecimal calculateBudgetedAllocationsInDateRange(@Param("userId") String userId,
        @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
        @Param("startDateTime") OffsetDateTime startDateTime, @Param("endDateTime") OffsetDateTime endDateTime);

    @Query("""
        SELECT t FROM Transaction t WHERE t.userId = :userId AND t.isDeleted = false AND t.isPaid = true
          AND t.budget.id = :budgetId AND (
            (t.referenceDate IS NOT NULL AND t.referenceDate BETWEEN :startDate AND :endDate)
            OR (t.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                AND t.spreadStart <= :endDate AND t.spreadEnd >= :startDate)
            OR (t.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                AND t.date >= :startDateTime AND t.date < :endExclusiveTime))
        """)
    List<Transaction> findDirectByBudgetIdAndDateInRange(@Param("budgetId") Long budgetId, @Param("userId") String userId,
        @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
        @Param("startDateTime") OffsetDateTime startDateTime, @Param("endExclusiveTime") OffsetDateTime endExclusiveTime);

    @Query("""
        SELECT DISTINCT t FROM TransactionBudgetAllocation a JOIN a.transaction t
        WHERE t.userId = :userId AND t.isDeleted = false AND t.isPaid = true AND a.budget.id = :budgetId AND (
            (a.referenceDate IS NOT NULL AND a.referenceDate BETWEEN :startDate AND :endDate)
            OR (a.referenceDate IS NULL AND t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                AND t.spreadStart <= :endDate AND t.spreadEnd >= :startDate)
            OR (a.referenceDate IS NULL AND (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                AND t.date >= :startDateTime AND t.date < :endExclusiveTime)
        )
        """)
    List<Transaction> findSplitByBudgetIdAndDateInRange(@Param("budgetId") Long budgetId, @Param("userId") String userId,
        @Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate,
        @Param("startDateTime") OffsetDateTime startDateTime, @Param("endExclusiveTime") OffsetDateTime endExclusiveTime);

    @Transactional(readOnly = true)
    default List<Transaction> findByBudgetIdAndDateInRange(Long budgetId, String userId, LocalDate startDate,
            LocalDate endDate, OffsetDateTime startDateTime, OffsetDateTime endExclusiveTime) {
        Map<Long, Transaction> results = new LinkedHashMap<>();
        findDirectByBudgetIdAndDateInRange(budgetId, userId, startDate, endDate, startDateTime, endExclusiveTime)
                .forEach(t -> results.put(t.getId(), t));
        findSplitByBudgetIdAndDateInRange(budgetId, userId, startDate, endDate, startDateTime, endExclusiveTime)
                .forEach(t -> results.putIfAbsent(t.getId(), t));
        return List.copyOf(results.values());
    }

    // Project only the dates needed to infer the first budget month, including split parts.
    @Query("""
        SELECT t.date, t.referenceDate, t.spreadStart, t.spreadEnd, a.id, a.referenceDate
        FROM Transaction t LEFT JOIN t.allocations a ON a.budget.id = :budgetId
        WHERE t.userId = :userId AND t.isDeleted = false
          AND (t.budget.id = :budgetId OR a.id IS NOT NULL)
        """)
    List<Object[]> findBudgetStartCandidates(@Param("budgetId") Long budgetId, @Param("userId") String userId);

    // find all transactions of a given month up to a certain date
    @Query("""
                SELECT t FROM Transaction t
                JOIN FETCH t.account
                LEFT JOIN FETCH t.destination
                LEFT JOIN FETCH t.budget
                WHERE t.userId = :userId
                  AND t.isDeleted = false
                  AND (
                      (t.spreadStart IS NOT NULL AND t.spreadEnd IS NOT NULL
                          AND t.spreadStart <= :endOfMonthDate
                          AND t.spreadEnd >= :startOfMonthDate
                      )
                      OR
                      (
                          (t.spreadStart IS NULL OR t.spreadEnd IS NULL)
                          AND t.date >= :startOfMonthDateTime
                          AND t.date <= :endOfMonthDateTime
                      )
                  )
                ORDER BY t.date DESC
            """)
    List<Transaction> findByUserIdAndDateRange(
            @Param("userId") String userId,
            @Param("startOfMonthDate") LocalDate startOfMonthDate,
            @Param("endOfMonthDate") LocalDate endOfMonthDate,
            @Param("startOfMonthDateTime") OffsetDateTime startOfMonthDateTime,
            @Param("endOfMonthDateTime") OffsetDateTime endOfMonthDateTime
    );

    /*Old*/

    @Query(value = """
            SELECT TO_CHAR(t.date, 'YYYY-MM') AS time, ABS(SUM(t.amount)) AS total
            FROM transaction t
            WHERE t.amount < 0 AND t.user_id = :userId
            GROUP BY TO_CHAR(t.date, 'YYYY-MM')
            ORDER BY TO_CHAR(t.date, 'YYYY-MM') ASC
            """, nativeQuery = true)
    List<MonthlyExpenseSummary> findMonthlyExpenseSummary(@Param("userId") String userId);
}
