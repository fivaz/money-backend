package com.example.money.controller;

import com.example.money.dto.BudgetDetailsDTO;
import com.example.money.dto.BudgetMonthlyAmountDTO;
import com.example.money.dto.BudgetWriteDTO;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import com.example.money.service.BudgetService;
import com.example.money.service.BudgetTagService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/budgets")
@RequiredArgsConstructor
public class BudgetController {

    private final BudgetRepository budgetRepository;

    private final TransactionRepository transactionRepository;

    private final BudgetService budgetService;

    private final BudgetTagService budgetTagService;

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
        return ResponseEntity.ok(detailsForMonth(budgets, targetMonth, false, zoneId));
    }

    private List<BudgetDetailsDTO> detailsForMonth(List<Budget> budgets, YearMonth month, boolean withCarryOver, ZoneId timezone) {
        Map<Long, List<BudgetMonthlyAmountDTO>> changes = budgetService.loadMonthlyAmounts(budgets);
        return budgets.stream().map(budget -> budgetService.buildBudgetDetails(
                budget, month, changes.getOrDefault(budget.getId(), List.of()), withCarryOver, timezone)).toList();
    }

    // TODO rename BudgetWithDetails to RolloverBudget
    // TODO rename is_accumulative to isRollover
    // TODO rename accumulative_amount to carryOverAmount
    @GetMapping("/with-carry-over")
    public ResponseEntity<?> getByDateWithDetails(
            @RequestParam String asOf,
            @RequestHeader(value = "X-User-Timezone", defaultValue = "UTC") String timezone,
            HttpServletRequest request) {

        String userId = (String) request.getAttribute("firebaseUid");
        LocalDate asOfDate = LocalDate.parse(asOf);
        YearMonth targetMonth = YearMonth.from(asOfDate);

        LocalDate firstDay = targetMonth.atDay(1);
        LocalDate lastDay = targetMonth.atEndOfMonth();

        List<Budget> budgets = budgetRepository
                .findBudgetsByUserIdWithinDateRangeSortOrderAsc(userId, firstDay, lastDay);

        return ResponseEntity.ok(detailsForMonth(budgets, targetMonth, true, ZoneId.of(timezone)));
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
    @Transactional
    public ResponseEntity<?> create(@RequestBody BudgetWriteDTO input, @RequestParam(required = false) LocalDate asOf, @RequestHeader(value = "X-User-Timezone", defaultValue = "UTC") String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        BigDecimal baseline = input.getBaseAmount() != null ? input.getBaseAmount() : input.getAmount();
        budgetService.validateAmounts(baseline, input.getMonthlyAmounts());
        Budget budget = input.toBudget();
        budget.setAmount(baseline);
        budget.setId(null);
        budget.setUserId(userId);
        // New items appear at the end, matching the frontend's insertion position.
        Integer highest = budgetRepository.findHighestSortOrder(userId);
        budget.setSortOrder(highest == null ? 0 : Math.addExact(highest, 1));
        Budget saved = budgetRepository.save(budget);
        budgetService.replaceMonthlyAmounts(saved, input.getMonthlyAmounts());
        budgetTagService.replace(saved, userId, input.getTagIds());
        YearMonth month = YearMonth.from(asOf != null ? asOf : LocalDate.now());
        return ResponseEntity.status(HttpStatus.CREATED).body(detailsForMonth(List.of(saved), month, true, ZoneId.of(timezone)).get(0));
    }

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody BudgetWriteDTO updated, @RequestParam(required = false) LocalDate asOf, @RequestHeader(value = "X-User-Timezone", defaultValue = "UTC") String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Budget> optional = budgetRepository.findById(id);
        if (optional.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "Budget not found."));
        }

        Budget budget = optional.get();
        if (!budget.getUserId().equals(userId) || budget.isDeleted()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Unauthorized or deleted budget."));
        }

        BigDecimal baseline = updated.getBaseAmount() != null ? updated.getBaseAmount() : updated.getAmount();
        if (updated.getBaseAmount() == null && updated.getMonthlyAmounts() == null
                && baseline != null && budget.getAmount() != null && baseline.compareTo(budget.getAmount()) != 0
                && !budgetService.loadMonthlyAmounts(List.of(budget)).getOrDefault(budget.getId(), List.of()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This budget has monthly changes. Refresh the app before changing its amount.");
        }
        budgetService.validateAmounts(baseline, updated.getMonthlyAmounts());
        budget.setName(updated.getName());
        budget.setSortOrder(updated.getSortOrder());
        budget.setAmount(baseline);
        budget.setIcon(updated.getIcon());
        budget.setParent(updated.getParent());
        budget.setStartAt(updated.getStartAt());
        budget.setEndAt(updated.getEndAt());
        budget.setAccumulative(updated.isAccumulative());

        Budget saved = budgetRepository.save(budget);
        budgetService.replaceMonthlyAmounts(saved, updated.getMonthlyAmounts());
        budgetTagService.replace(saved, userId, updated.getTagIds());
        YearMonth month = YearMonth.from(asOf != null ? asOf : LocalDate.now());
        return ResponseEntity.ok(detailsForMonth(List.of(saved), month, true, ZoneId.of(timezone)).get(0));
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