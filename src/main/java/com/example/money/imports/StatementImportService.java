package com.example.money.imports;

import com.example.money.entity.Account;
import com.example.money.entity.Budget;
import com.example.money.entity.Transaction;
import com.example.money.repository.AccountRepository;
import com.example.money.repository.BudgetRepository;
import com.example.money.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

import static com.example.money.imports.ImportRequests.*;

@Service
@RequiredArgsConstructor
public class StatementImportService {
    private final StatementImportRepository imports;
    private final TransactionRepository transactions;
    private final AccountRepository accounts;
    private final BudgetRepository budgets;
    private static final Set<String> CURRENCIES = Set.of("CHF", "USD", "EUR");
    private static final long MAX_AMOUNT = 100_000_000_000L;

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    private static void validateAccountHash(String hash) {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw invalid("Invalid statement account fingerprint.");
    }
    private static void validateReference(String reference, String currency) {
        if (reference == null || !reference.matches("[0-9]{1,30}") || currency == null || !CURRENCIES.contains(currency))
            throw invalid("Invalid statement reference or currency.");
    }
    private static String key(String currency, String reference) { return currency + ":" + reference; }

    @Transactional(readOnly = true)
    public List<String> check(String userId, Check request) {
        if (request == null) throw invalid("Invalid request.");
        validateAccountHash(request.account());
        if (request.references() == null || request.references().size() > 2000) throw invalid("Invalid references.");
        request.references().forEach(r -> { if (r == null) throw invalid("Invalid reference."); validateReference(r.reference(), r.currency()); });
        if (request.references().isEmpty()) return List.of();
        Set<String> requested = request.references().stream().map(r -> key(r.currency(), r.reference())).collect(Collectors.toSet());
        return transactions.findByUserIdAndSourceAccountHashAndSourceReferenceIn(userId, request.account(),
                        request.references().stream().map(Reference::reference).distinct().toList()).stream()
                .map(t -> key(t.getSourceCurrency(), t.getSourceReference())).filter(requested::contains).distinct().toList();
    }

    @Transactional(readOnly = true)
    public List<Suggestion> suggestions(String userId, SuggestionRequest request) {
        if (request == null || request.names() == null || request.names().size() > 2000 ||
                request.names().stream().anyMatch(name -> name == null || name.length() > 100)) throw invalid("Invalid descriptions.");
        List<String> names = request.names().stream().map(name -> name.trim().toLowerCase(Locale.ROOT)).distinct().filter(name -> !name.isEmpty()).toList();
        if (names.isEmpty()) return List.of();
        Map<String, Long> matches = new HashMap<>();
        for (Transaction transaction : transactions.findBudgetSuggestions(userId, names))
            matches.putIfAbsent(transaction.getDescription().trim().toLowerCase(Locale.ROOT), transaction.getBudget().getId());
        List<Suggestion> result = new ArrayList<>();
        for (int i = 0; i < request.names().size(); i++) {
            Long budgetId = matches.get(request.names().get(i).trim().toLowerCase(Locale.ROOT));
            if (budgetId != null) result.add(new Suggestion(i, budgetId));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<BudgetOption> budgetOptions(String userId) {
        return budgets.findByUserIdAndIsDeletedFalseOrderBySortOrderAsc(userId).stream()
                .map(b -> new BudgetOption(b.getId(), b.getName(), b.getIcon(), b.getStartAt(), b.getEndAt())).toList();
    }

    @Transactional(readOnly = true)
    public List<History> history(String userId) {
        return imports.findTop50ByUserIdAndDeletedFalseOrderByCreatedAtDesc(userId).stream()
                .map(i -> new History(i.getId(), i.getFileName(), i.getCreatedAt(), i.getCount())).toList();
    }

    @Transactional
    public Result save(String userId, Save request, String timezone) {
        if (request == null) throw invalid("Invalid request.");
        validateAccountHash(request.account());
        if (request.fileName() == null || request.fileName().isBlank() || request.fileName().length() > 255 ||
                request.accountId() == null || request.rows() == null || request.rows().isEmpty() || request.rows().size() > 2000)
            throw invalid("Invalid import details.");
        ZoneId zone;
        try { zone = ZoneId.of(timezone); } catch (Exception e) { throw invalid("Invalid timezone."); }
        Account account = accounts.findByIdAndUserIdAndIsDeletedFalse(request.accountId(), userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid account."));
        Set<String> selected = new HashSet<>();
        Map<Long, Budget> selectedBudgets = new HashMap<>();
        Map<LocalDate, Integer> lastPosition = new HashMap<>();
        Map<String, OffsetDateTime> orderedDates = new HashMap<>();
        for (Row row : request.rows()) {
            if (row == null) throw invalid("Invalid transaction.");
            validateReference(row.reference(), row.sourceCurrency());
            if (!selected.add(key(row.sourceCurrency(), row.reference()))) throw invalid("The selection contains duplicate references.");
            if (row.date() == null || row.description() == null || row.description().isBlank() || row.description().length() > 100 ||
                    row.amount() == null || row.amount() <= 0 || row.amount() > MAX_AMOUNT ||
                    row.originalAmount() == null || row.originalAmount() <= 0 || row.originalAmount() > MAX_AMOUNT ||
                    !("expense".equals(row.kind()) || "income".equals(row.kind())) ||
                    ("income".equals(row.kind()) && row.budgetId() != null) ||
                    ("CHF".equals(row.sourceCurrency()) && !row.amount().equals(row.originalAmount()))) throw invalid("Invalid transaction details.");
            int previousPosition = lastPosition.getOrDefault(row.date(), -1);
            int position = row.statementOrder() == null ? previousPosition + 1 : row.statementOrder();
            if (position < 0 || position > 720 || position <= previousPosition)
                throw invalid("Invalid statement order for the transaction date.");
            // Descending timestamps make the app's default newest-first sort match the statement's row order.
            LocalDateTime localTime = row.date().atTime(12, 0).minusMinutes(position);
            var offsets = zone.getRules().getValidOffsets(localTime);
            if (offsets.size() != 1)
                throw invalid("Cannot assign a unique time during the timezone transition; import a smaller statement.");
            orderedDates.put(key(row.sourceCurrency(), row.reference()), OffsetDateTime.of(localTime, offsets.get(0)));
            lastPosition.put(row.date(), position);
            if (row.budgetId() != null) {
                Budget budget = selectedBudgets.computeIfAbsent(row.budgetId(), id -> budgets.findByIdAndUserIdAndIsDeletedFalse(id, userId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid budget.")));
                YearMonth month = YearMonth.from(row.date());
                if ((budget.getStartAt() != null && budget.getStartAt().isAfter(month.atEndOfMonth())) ||
                        (budget.getEndAt() != null && budget.getEndAt().isBefore(month.atDay(1)))) throw invalid("Budget is not active for the transaction date.");
            }
        }
        Set<String> existing = new HashSet<>(check(userId, new Check(request.account(), request.rows().stream()
                .map(r -> new Reference(r.reference(), r.sourceCurrency())).toList())));
        List<Row> fresh = request.rows().stream().filter(r -> !existing.contains(key(r.sourceCurrency(), r.reference()))).toList();
        if (fresh.isEmpty()) return new Result(0, request.rows().size());
        StatementImport batch = new StatementImport();
        batch.setUserId(userId); batch.setFileName(request.fileName().trim()); batch.setCreatedAt(Instant.now()); batch.setCount(fresh.size());
        imports.save(batch);
        List<Transaction> entities = new ArrayList<>();
        for (Row row : fresh) {
            Transaction tx = new Transaction();
            tx.setUserId(userId); tx.setDescription(row.description().trim());
            // Money stores transaction amounts in integer rappen, including imported CHF equivalents.
            BigDecimal amount = BigDecimal.valueOf(row.amount());
            tx.setAmount("expense".equals(row.kind()) ? amount.negate() : amount);
            tx.setDate(orderedDates.get(key(row.sourceCurrency(), row.reference())));
            tx.setAccount(account); tx.setBudget(row.budgetId() == null ? null : selectedBudgets.get(row.budgetId())); tx.setPaid(true);
            if (tx.getBudget() != null) {
                com.example.money.entity.TransactionBudgetAllocation allocation = new com.example.money.entity.TransactionBudgetAllocation();
                allocation.setTransaction(tx); allocation.setBudget(tx.getBudget()); allocation.setAmount(tx.getAmount().abs());
                tx.getAllocations().add(allocation);
            }
            tx.setStatementImportId(batch.getId()); tx.setSourceAccountHash(request.account());
            tx.setSourceCurrency(row.sourceCurrency()); tx.setSourceReference(row.reference());
            tx.setSourceValueDate(row.valueDate()); tx.setSourceOriginalAmount(row.originalAmount());
            entities.add(tx);
        }
        // The database uniqueness constraint also protects simultaneous imports. A conflict rolls back the entire batch.
        transactions.saveAllAndFlush(entities);
        return new Result(fresh.size(), request.rows().size() - fresh.size());
    }

    @Transactional
    public int undo(String userId, Long id) {
        StatementImport batch = imports.findByIdAndUserIdAndDeletedFalse(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Import not found."));
        List<Transaction> rows = transactions.findByUserIdAndStatementImportId(userId, id);
        int count = 0;
        for (Transaction row : rows) {
            if (!row.isDeleted()) { row.setDeleted(true); count++; }
            // Release the deduplication key so an explicitly undone import can be imported again.
            row.setSourceAccountHash(null); row.setSourceCurrency(null); row.setSourceReference(null);
        }
        transactions.saveAll(rows); batch.setDeleted(true); imports.save(batch);
        return count;
    }
}
