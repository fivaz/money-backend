package com.example.money.service;

import com.example.money.dto.BudgetDetailsDTO;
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

    public BudgetService(TransactionRepository transactionRepository) {
        this.transactionRepository = transactionRepository;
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

    public BudgetDetailsDTO buildBudgetDetails(Budget budget, YearMonth targetMonth) {
        BudgetDetailsDTO dto = getDTO(budget);
        dto.setParent(getParentDTO(budget));

        BigDecimal accumulativeAmount = computeAccumulativeAmount(budget, targetMonth);
        dto.setAccumulativeAmount(accumulativeAmount);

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

    private BigDecimal computeAccumulativeAmount(Budget budget, YearMonth targetMonth) {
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

        int monthsBetween = monthsBetweenInclusive(startDate, targetMonth);

        return budget.getAmount()
                .multiply(BigDecimal.valueOf(monthsBetween))
                .add(previousTransactionsSum);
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
