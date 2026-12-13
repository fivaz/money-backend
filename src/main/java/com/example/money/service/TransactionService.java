package com.example.money.service;

import com.example.money.entity.Account;
import com.example.money.entity.Transaction;
import com.example.money.entity.Budget;
import com.example.money.entity.TransactionBudgetAllocation;
import com.example.money.repository.BudgetRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;

    private final AccountRepository accountRepository;
    private final BudgetRepository budgetRepository;

    public record BudgetAssignment(Budget budget, List<TransactionBudgetAllocation> allocations) {}

    /** Resolve single-budget requests without storing a duplicate allocation. */
    public BudgetAssignment validatedAssignment(Transaction input, String userId, Transaction existing) {
        List<TransactionBudgetAllocation> requested = input.getAllocations();
        if (requested == null || requested.isEmpty()) {
            Budget budget = hasBudget(input) ? resolveBudget(input.getBudget().getId(), userId, existing) : null;
            return new BudgetAssignment(budget, List.of());
        }
        if (input.getAmount() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Amount is required.");
        if (requested.size() > 100 || (requested.size() > 1 && hasBudget(input))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A split cannot also have a single budget.");
        }
        Set<Long> seenIds = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        List<TransactionBudgetAllocation> result = new ArrayList<>();
        for (TransactionBudgetAllocation part : requested) {
            if (part == null || part.getAmount() == null || part.getAmount().signum() < 0 ||
                    (requested.size() > 1 && (part.getAmount().signum() == 0 || part.getAmount().stripTrailingZeros().scale() > 0))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Split amounts must be positive whole rappen.");
            }
            if (part.getId() != null && (!seenIds.add(part.getId()) || existing == null || existing.getAllocations().stream()
                    .noneMatch(old -> part.getId().equals(old.getId())))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid transaction part.");
            }
            Budget budget = part.getBudget() == null ? null : resolveBudget(part.getBudget().getId(), userId, existing);
            TransactionBudgetAllocation resolved = new TransactionBudgetAllocation();
            resolved.setId(part.getId());
            resolved.setBudget(budget);
            resolved.setAmount(part.getAmount());
            resolved.setDescription(part.getDescription() == null ? (input.getDescription() == null ? "" : input.getDescription()) : part.getDescription());
            resolved.setReferenceDate(part.getReferenceDate() == null ? input.getReferenceDate() : part.getReferenceDate());
            result.add(resolved);
            total = total.add(part.getAmount());
        }
        if (requested.size() == 1 && hasBudget(input) && (result.get(0).getBudget() == null ||
                !input.getBudget().getId().equals(result.get(0).getBudget().getId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Budget and allocation must match.");
        }
        if (total.compareTo(input.getAmount().abs()) != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Allocation amounts must equal the transaction amount.");
        }
        if (result.size() == 1) {
            input.setReferenceDate(result.get(0).getReferenceDate());
            input.setDescription(result.get(0).getDescription());
            return new BudgetAssignment(result.get(0).getBudget(), List.of());
        }
        return new BudgetAssignment(null, result);
    }

    private Budget resolveBudget(Long id, String userId, Transaction existing) {
        if (id == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid budget.");
        Budget budget = budgetRepository.findById(id)
                .filter(candidate -> userId.equals(candidate.getUserId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid budget."));
        boolean previouslyAssigned = existing != null &&
                ((existing.getBudget() != null && id.equals(existing.getBudget().getId())) ||
                 (existing.getAllocations() != null && existing.getAllocations().stream()
                         .anyMatch(part -> part.getBudget() != null && id.equals(part.getBudget().getId()))));
        if (budget.isDeleted() && !previouslyAssigned) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid budget.");
        }
        return budget;
    }

    public void replaceAllocations(Transaction target, List<TransactionBudgetAllocation> requested) {
        List<TransactionBudgetAllocation> existing = target.getAllocations();
        if (existing == null) { existing = new ArrayList<>(); target.setAllocations(existing); }
        Set<Long> wanted = new HashSet<>();
        for (TransactionBudgetAllocation part : requested) if (part.getId() != null) wanted.add(part.getId());
        existing.removeIf(part -> part.getId() != null && !wanted.contains(part.getId()));
        for (TransactionBudgetAllocation part : requested) {
            TransactionBudgetAllocation match = part.getId() == null ? null : existing.stream()
                    .filter(old -> part.getId().equals(old.getId())).findFirst().orElse(null);
            if (match == null) {
                part.setTransaction(target);
                existing.add(part);
            } else {
                match.setBudget(part.getBudget());
                match.setAmount(part.getAmount());
                match.setDescription(part.getDescription());
                match.setReferenceDate(part.getReferenceDate());
            }
        }
    }

    public boolean hasBudget(Transaction transaction) {
        return transaction.getBudget() != null && transaction.getBudget().getId() != null;
    }

    public Transaction saveTransactionWithAccountChecks(Transaction transaction, String userId) {
        // Validate account
        if (doesNotOwnAccount(transaction.getAccount(), userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid account");
        }

        // Validate destination account if present
        if (transaction.getDestination() != null && doesNotOwnAccount(transaction.getDestination(), userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid destination account");
        }

        return transactionRepository.save(transaction);
    }

    public boolean doesNotOwnAccount(Account account, String userId) {
        return account == null ||
                accountRepository.findByIdAndUserIdAndIsDeletedFalse(account.getId(), userId).isEmpty();
    }

    public void copyUpdatableFields(Transaction source, Transaction target) {
        target.setDescription(source.getDescription());
        target.setAmount(source.getAmount());
        target.setDate(source.getDate());
        target.setReferenceDate(source.getReferenceDate());
        target.setPaid(source.isPaid());
        target.setSpreadStart(source.getSpreadStart());
        target.setSpreadEnd(source.getSpreadEnd());
        target.setAccount(source.getAccount());
        target.setDestination(source.getDestination());
        // Note: userId, id, and deleted flags should never be copied blindly
    }
}
