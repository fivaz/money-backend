package com.example.money.controller;

import com.example.money.dto.MonthlyExpenseSummary;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import org.springframework.transaction.annotation.Transactional;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import com.example.money.service.TransactionService;
import com.example.money.service.TransactionTagService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionRepository transactionRepository;

    private final BudgetRepository budgetRepository;

    private final TransactionService transactionService;

    private final TransactionTagService transactionTagService;

    @GetMapping("/search")
    public ResponseEntity<Page<Transaction>> searchTransactions(
            @RequestParam String query,
            @PageableDefault(size = 10) Pageable pageable,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("firebaseUid");

        if (query != null && !query.isBlank()) {
            query = query.trim().toLowerCase();
        }

        Page<Transaction> result = transactionRepository.searchByDescriptionOrBudgetName(userId, query, pageable);
        return ResponseEntity.ok(result);
    }

    @GetMapping
    public ResponseEntity<List<Transaction>> getTransactionsByMonth(
            @RequestParam String asOf,
            @RequestHeader("X-User-Timezone") String timezone,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("firebaseUid");

        ZoneId zoneId = ZoneId.of(timezone);

        // Parse the asOf string (yyyy-MM-dd)
        LocalDate asOfDate = LocalDate.parse(asOf);

        // Convert the specific date to the YearMonth representation
        YearMonth ym = YearMonth.from(asOfDate);

        // Start of month in user timezone
        ZonedDateTime startOfMonth = ym.atDay(1).atStartOfDay(zoneId);
        // Date at 23:59:59 in user timezone (end of the asOf day)
        ZonedDateTime endOfDay = asOfDate.atTime(LocalTime.of(23, 59, 59)).atZone(zoneId);

        OffsetDateTime startOfMonthUTC = startOfMonth.toOffsetDateTime();
        OffsetDateTime endOfDayUTC = endOfDay.toOffsetDateTime();

        LocalDate startOfMonthDate = startOfMonth.toLocalDate();
        //noinspection UnnecessaryLocalVariable
        LocalDate endOfMonthDate = asOfDate;

        List<Transaction> transactions = transactionRepository.findByUserIdAndDateRange(
                userId,
                startOfMonthDate,
                endOfMonthDate,
                startOfMonthUTC,
                endOfDayUTC
        );

        return ResponseEntity.ok(transactions);
    }

    @GetMapping("/overview")
    public ResponseEntity<List<Transaction>> getOverviewTransactions(
            @RequestParam LocalDate from,
            @RequestParam LocalDate through,
            @RequestHeader("X-User-Timezone") String timezone,
            HttpServletRequest request) {
        if (through.isBefore(from) || through.isAfter(from.plusMonths(24))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid overview date range");
        }
        String userId = (String) request.getAttribute("firebaseUid");
        ZoneId zone = ZoneId.of(timezone);
        LocalDate endExclusive = through.plusDays(1);
        return ResponseEntity.ok(transactionRepository.findForOverview(userId, from, endExclusive,
                from.atStartOfDay(zone).toOffsetDateTime(),
                endExclusive.atStartOfDay(zone).toOffsetDateTime()));
    }

    @GetMapping("/monthly-summary")
    public ResponseEntity<List<MonthlyExpenseSummary>> getMonthlySummary(HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        List<MonthlyExpenseSummary> summary = transactionRepository.findMonthlyExpenseSummary(userId);
        return ResponseEntity.ok(summary);
    }

    @PostMapping
    @Transactional
    public ResponseEntity<?> create(@RequestBody Transaction transaction, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        transaction.setUserId(userId);
        transaction.setId(null);

        TransactionService.BudgetAssignment assignment = transactionService.validatedAssignment(transaction, userId, null);
        transaction.setAllocations(new java.util.ArrayList<>());
        transactionService.replaceAllocations(transaction, assignment.allocations());

        transaction.setBudget(assignment.budget());
        if (assignment.allocations().size() > 1) transaction.setReferenceDate(null);

        transactionTagService.replace(transaction, userId, transaction.getRequestedTagIds());
        Transaction saved = transactionService.saveTransactionWithAccountChecks(transaction, userId);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<?> update(@PathVariable Long id,
                                    @RequestBody Transaction updated,
                                    HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Transaction> optionalTx = transactionRepository.findById(id);
        if (optionalTx.isEmpty()) {
            return ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Transaction not found."));
        }

        Transaction tx = optionalTx.get();
        if (!tx.getUserId().equals(userId) || tx.isDeleted()) {
            return ResponseEntity
                    .status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Unauthorized or deleted transaction."));
        }

        TransactionService.BudgetAssignment assignment = transactionService.validatedAssignment(updated, userId, tx);

        // Validate account
        if (transactionService.doesNotOwnAccount(updated.getAccount(), userId)) {
            return ResponseEntity
                    .status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Invalid account"));
        }

        // Validate destination
        if (updated.getDestination() != null && transactionService.doesNotOwnAccount(updated.getDestination(), userId)) {
            return ResponseEntity
                    .status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Invalid destination account"));
        }

        // Apply updates to transaction only after all validation succeeds.
        tx.setBudget(assignment.budget());
        transactionService.copyUpdatableFields(updated, tx);
        if (assignment.allocations().size() > 1) tx.setReferenceDate(null);
        transactionService.replaceAllocations(tx, assignment.allocations());
        transactionTagService.replace(tx, userId, updated.getRequestedTagIds());

        Transaction saved = transactionRepository.save(tx);
        return ResponseEntity.ok(saved);
    }


    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Transaction> optionalTx = transactionRepository.findById(id);
        if (optionalTx.isEmpty()) {
            return ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Transaction not found."));
        }

        Transaction tx = optionalTx.get();
        if (!tx.getUserId().equals(userId)) {
            return ResponseEntity
                    .status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Unauthorized to delete this transaction."));
        }

        if (tx.isDeleted()) {
            return ResponseEntity
                    .status(HttpStatus.GONE)
                    .body(Map.of("message", "Transaction already deleted."));
        }

        tx.setDeleted(true);
        transactionRepository.save(tx);
        return ResponseEntity.ok(Map.of("message", "Transaction deleted successfully."));
    }
}