package com.example.money.service;

import com.example.money.dto.BudgetDetailsDTO;
import com.example.money.dto.BudgetMonthlyAmountDTO;
import com.example.money.entity.BudgetMonthlyAmount;
import com.example.money.repository.BudgetMonthlyAmountRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.stream.Collectors;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.TransactionRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.ZoneOffset;

@Service
public class BudgetService {

    private final TransactionRepository transactionRepository;

    private final BudgetMonthlyAmountRepository monthlyAmountRepository;

    public BudgetService(TransactionRepository transactionRepository, BudgetMonthlyAmountRepository monthlyAmountRepository) {
        this.transactionRepository = transactionRepository;
        this.monthlyAmountRepository = monthlyAmountRepository;
    }

    public Map<Long, List<BudgetMonthlyAmountDTO>> loadMonthlyAmounts(List<Budget> budgets) {
        if (budgets.isEmpty()) return Map.of();
        return monthlyAmountRepository.findByBudgetIdIn(budgets.stream().map(Budget::getId).toList()).stream()
                .filter(change -> !change.isDeleted())
                .collect(Collectors.groupingBy(change -> change.getBudget().getId(), Collectors.mapping(
                        change -> new BudgetMonthlyAmountDTO(change.getEffectiveMonth(), change.getAmount()), Collectors.toList())));
    }

    public void validateAmounts(BigDecimal baseAmount, List<BudgetMonthlyAmountDTO> changes) {
        validateAmount(baseAmount);
        if (changes == null) return;
        Set<LocalDate> months = new HashSet<>();
        for (BudgetMonthlyAmountDTO change : changes) {
            if (change == null || change.effectiveMonth() == null || change.effectiveMonth().getDayOfMonth() != 1 || !months.add(change.effectiveMonth()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Monthly changes must have unique first-of-month dates.");
            validateAmount(change.amount());
        }
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() < 0 || amount.stripTrailingZeros().scale() > 0 || amount.precision() > 15)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Budget amounts must be non-negative whole rappen.");
    }

    // Reuse soft-deleted rows so the unique budget/month constraint remains valid.
    public void replaceMonthlyAmounts(Budget budget, List<BudgetMonthlyAmountDTO> changes) {
        if (changes == null) return; // Older clients leave the schedule untouched.
        List<BudgetMonthlyAmount> existing = monthlyAmountRepository.findByBudgetId(budget.getId());
        Map<LocalDate, BudgetMonthlyAmount> byMonth = existing.stream().collect(Collectors.toMap(BudgetMonthlyAmount::getEffectiveMonth, c -> c));
        existing.forEach(change -> change.setDeleted(true));
        for (BudgetMonthlyAmountDTO incoming : changes) {
            BudgetMonthlyAmount change = byMonth.get(incoming.effectiveMonth());
            if (change == null) {
                change = new BudgetMonthlyAmount();
                change.setBudget(budget);
                change.setEffectiveMonth(incoming.effectiveMonth());
                existing.add(change);
            }
            change.setAmount(incoming.amount());
            change.setDeleted(false);
        }
        monthlyAmountRepository.saveAll(existing);
    }

    public BigDecimal effectiveAmount(BigDecimal baseline, List<BudgetMonthlyAmountDTO> changes, YearMonth month) {
        BigDecimal amount = baseline == null ? BigDecimal.ZERO : baseline;
        for (BudgetMonthlyAmountDTO change : changes.stream().sorted(Comparator.comparing(BudgetMonthlyAmountDTO::effectiveMonth)).toList()) {
            if (YearMonth.from(change.effectiveMonth()).isAfter(month)) break;
            amount = change.amount();
        }
        return amount;
    }

    public static BudgetDetailsDTO getDTO(Budget budget) {
        BudgetDetailsDTO budgetDTO = new BudgetDetailsDTO();
        budgetDTO.setId(budget.getId());
        budgetDTO.setUserId(budget.getUserId());
        budgetDTO.setName(budget.getName());
        budgetDTO.setSortOrder(budget.getSortOrder());
        budgetDTO.setCreatedAt(budget.getCreatedAt());
        budgetDTO.setAmount(budget.getAmount());
        budgetDTO.setIcon(budget.getIcon());
        budgetDTO.setAccumulative(budget.isAccumulative());
        budgetDTO.setStartAt(budget.getStartAt());
        budgetDTO.setEndAt(budget.getEndAt());
        return budgetDTO;
    }

    public BudgetDetailsDTO buildBudgetDetails(Budget budget, YearMonth targetMonth, List<BudgetMonthlyAmountDTO> changes, boolean withCarryOver) {
        BudgetDetailsDTO dto = getDTO(budget);
        dto.setParent(getParentDTO(budget));
        dto.setBaseAmount(budget.getAmount() == null ? BigDecimal.ZERO : budget.getAmount());
        dto.setMonthlyAmounts(changes.stream().sorted(Comparator.comparing(BudgetMonthlyAmountDTO::effectiveMonth)).toList());
        dto.setAmount(effectiveAmount(budget.getAmount(), changes, targetMonth));
        if (withCarryOver) dto.setAccumulativeAmount(computeAccumulativeAmount(budget, targetMonth, changes));
        return dto;
    }

    private BudgetDetailsDTO getParentDTO(Budget budget) {
        if (budget.getParent() != null) {
            return getDTO(budget.getParent());
        } else {
            return null;
        }
    }

    public static int monthsBetweenInclusive(LocalDate start, YearMonth endMonth) {
        YearMonth startMonth = YearMonth.from(start);
        return (int) ChronoUnit.MONTHS.between(startMonth, endMonth);
    }

    private BigDecimal computeAccumulativeAmount(Budget budget, YearMonth targetMonth, List<BudgetMonthlyAmountDTO> changes) {
        if (!budget.isAccumulative()) {
            return BigDecimal.ZERO;
        }

        LocalDate startDate = budget.getStartAt();
        if (startDate == null || !YearMonth.from(startDate).isBefore(targetMonth)) {
            return BigDecimal.ZERO;
        }

        LocalDate endDate = targetMonth.minusMonths(1).atEndOfMonth();

        OffsetDateTime startDateTime = startDate.atStartOfDay().atOffset(ZoneOffset.UTC);
        OffsetDateTime endDateTime = endDate.atTime(LocalTime.MAX).atOffset(ZoneOffset.UTC);

        BigDecimal previousTransactionsSum = transactionRepository
                .findByBudgetIdAndDateInRange(budget.getId(), startDate, endDate, startDateTime, endDateTime)
                .stream()
                .map(transaction -> amountForBudgetInRange(transaction, budget.getId(), startDate, endDate, startDateTime, endDateTime))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        YearMonth startMonth = YearMonth.from(startDate);
        YearMonth cursor = startMonth;
        BigDecimal active = effectiveAmount(budget.getAmount(), changes, cursor);
        BigDecimal total = BigDecimal.ZERO;
        for (BudgetMonthlyAmountDTO change : changes.stream().sorted(Comparator.comparing(BudgetMonthlyAmountDTO::effectiveMonth)).toList()) {
            YearMonth month = YearMonth.from(change.effectiveMonth());
            if (!month.isAfter(startMonth)) continue;
            if (!month.isBefore(targetMonth)) break;
            total = total.add(active.multiply(BigDecimal.valueOf(ChronoUnit.MONTHS.between(cursor, month))));
            cursor = month;
            active = change.amount();
        }
        total = total.add(active.multiply(BigDecimal.valueOf(ChronoUnit.MONTHS.between(cursor, targetMonth))));
        return total.add(previousTransactionsSum);
    }
    private BigDecimal amountForBudgetInRange(Transaction transaction, Long budgetId, LocalDate start, LocalDate end,
                                               OffsetDateTime startTime, OffsetDateTime endTime) {
        if (transaction.getAllocations() == null || transaction.getAllocations().isEmpty()) return transaction.amountForBudget(budgetId);
        return transaction.getAllocations().stream()
                .filter(part -> part.getBudget() != null && budgetId.equals(part.getBudget().getId()))
                .filter(part -> {
                    LocalDate reference = part.getReferenceDate();
                    if (reference != null) return !reference.isBefore(start) && !reference.isAfter(end);
                    if (transaction.getSpreadStart() != null && transaction.getSpreadEnd() != null)
                        return !transaction.getSpreadStart().isAfter(end) && !transaction.getSpreadEnd().isBefore(start);
                    return !transaction.getDate().isBefore(startTime) && !transaction.getDate().isAfter(endTime);
                })
                .map(part -> part.getAmount().multiply(BigDecimal.valueOf(transaction.getAmount().signum())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

}
