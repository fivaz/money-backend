package com.example.money.controller;

import com.example.money.dto.BudgetDetailsDTO;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import com.example.money.service.BudgetService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/budgets")
@RequiredArgsConstructor
public class BudgetController {

    private final BudgetRepository budgetRepository;

    private final TransactionRepository transactionRepository;

    private final BudgetService budgetService;

    @GetMapping
    public ResponseEntity<?> getByDate(
            @RequestParam String asOf,
            @RequestHeader("X-User-Timezone") String timezone,
            HttpServletRequest request) {

        String userId = (String) request.getAttribute("firebaseUid");
        ZoneId zoneId = ZoneId.of(timezone);
        LocalDate asOfDate = LocalDate.parse(asOf);
        LocalDate zonefiedLocalDate = asOfDate.atStartOfDay(zoneId).toLocalDate();
        YearMonth targetMonth = YearMonth.from(zonefiedLocalDate);

        LocalDate firstDay = targetMonth.atDay(1);
        LocalDate lastDay = targetMonth.atEndOfMonth();

        List<Budget> budgets = budgetRepository.findBudgetsByUserIdWithinDateRangeSortOrderAsc(userId, firstDay, lastDay);
        return ResponseEntity.ok(budgets);
    }

    // TODO rename BudgetWithDetails to RolloverBudget
    // TODO rename is_accumulative to isRollover
    // TODO rename accumulative_amount to carryOverAmount
    @GetMapping("/with-carry-over")
    public ResponseEntity<?> getByDateWithDetails(
            @RequestParam String asOf,
            HttpServletRequest request) {

        String userId = (String) request.getAttribute("firebaseUid");
        LocalDate asOfDate = LocalDate.parse(asOf);
        YearMonth targetMonth = YearMonth.from(asOfDate);

        LocalDate firstDay = targetMonth.atDay(1);
        LocalDate lastDay = targetMonth.atEndOfMonth();

        List<Budget> budgets = budgetRepository
                .findBudgetsByUserIdWithinDateRangeSortOrderAsc(userId, firstDay, lastDay);

        List<BudgetDetailsDTO> details = budgets.stream()
                .filter(budget -> !budget.isDeleted())
                .map(budget -> budgetService.buildBudgetDetails(budget, targetMonth))
                .collect(Collectors.toList());

        return ResponseEntity.ok(details);
    }

    @GetMapping("/{id}/transactions")
    public ResponseEntity<?> getTransactionsByBudgetAndMonth(
            @PathVariable Long id,
            @RequestParam String asOf,
            @RequestHeader("X-User-Timezone") String timezone,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Budget> optionalBudget = budgetRepository.findById(id);
        if (optionalBudget.isEmpty() || optionalBudget.get().isDeleted() || !optionalBudget.get().getUserId().equals(userId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Budget not found."));
        }

        ZoneId zoneId = ZoneId.of(timezone);

        LocalDate asOfDate = LocalDate.parse(asOf);

        YearMonth ym = YearMonth.from(asOfDate);

        // Start of month in user timezone
        ZonedDateTime startOfMonth = ym.atDay(1).atStartOfDay(zoneId);
        // Start of next month in user timezone
        ZonedDateTime startOfNextMonth = ym.plusMonths(1).atDay(1).atStartOfDay(zoneId);

        OffsetDateTime startOfMonthUTC = startOfMonth.toOffsetDateTime();
        OffsetDateTime startOfNextMonthUTC = startOfNextMonth.toOffsetDateTime();

        LocalDate startOfMonthDate = startOfMonth.toLocalDate();
        LocalDate endOfMonthDate = startOfMonth.plusMonths(1).minusDays(1).toLocalDate();

        List<Transaction> transactions = transactionRepository
                .findByBudgetIdAndUserIdAndDateRange(
                        id,
                        userId,
                        startOfMonthDate,
                        endOfMonthDate,
                        startOfMonthUTC,
                        startOfNextMonthUTC
                );
        return ResponseEntity.ok(transactions);
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Budget budget, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        try {
            budget.setId(null);
            budget.setUserId(userId);
            // New items appear at the top, matching the frontend's insertion position.
            Integer lowest = budgetRepository.findLowestSortOrder(userId);
            budget.setSortOrder(lowest == null ? 0 : Math.subtractExact(lowest, 1));
            Budget saved = budgetRepository.save(budget);
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", "Failed to create budget: " + e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody Budget updated, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Budget> optional = budgetRepository.findById(id);
        if (optional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Budget not found."));
        }

        Budget budget = optional.get();
        if (!budget.getUserId().equals(userId) || budget.isDeleted()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Unauthorized or deleted budget."));
        }

        budget.setName(updated.getName());
        budget.setSortOrder(updated.getSortOrder());
        budget.setAmount(updated.getAmount());
        budget.setIcon(updated.getIcon());
        budget.setParent(updated.getParent());
        budget.setStartAt(updated.getStartAt());
        budget.setEndAt(updated.getEndAt());
        budget.setAccumulative(updated.isAccumulative());

        Budget saved = budgetRepository.save(budget);
        return ResponseEntity.ok(saved);
    }

    @PutMapping("/reorder")
    public ResponseEntity<?> reorder(@RequestBody List<Budget> reorderedBudgets, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        List<Budget> toSave = new ArrayList<>();

        for (int i = 0; i < reorderedBudgets.size(); i++) {
            Budget incoming = reorderedBudgets.get(i);

            Optional<Budget> optional = budgetRepository.findById(incoming.getId());
            if (optional.isEmpty()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Budget not found: ID " + incoming.getId()));
            }

            Budget budget = optional.get();

            if (!budget.getUserId().equals(userId) || budget.isDeleted()) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Unauthorized to reorder budget: ID " + budget.getId()));
            }

            // Update sort order to match new position
            budget.setSortOrder(i);
            toSave.add(budget);
        }

        budgetRepository.saveAll(toSave);

        return ResponseEntity.ok(Map.of("message", "Budgets reordered."));
    }


    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Budget> optional = budgetRepository.findById(id);
        if (optional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Budget not found."));
        }

        Budget budget = optional.get();
        if (!budget.getUserId().equals(userId) || budget.isDeleted()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Unauthorized or already deleted."));
        }

        budget.setDeleted(true);
        budgetRepository.save(budget);

        return ResponseEntity.ok(Map.of("message", "Budget deleted."));
    }
}