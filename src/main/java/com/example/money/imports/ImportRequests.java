package com.example.money.imports;

import java.time.LocalDate;
import java.util.List;

public final class ImportRequests {
    private ImportRequests() {}
    public record Reference(String reference, String currency) {}
    public record Check(String account, List<Reference> references) {}
    public record Row(String reference, LocalDate date, LocalDate valueDate, String description,
                      Long amount, String sourceCurrency, Long originalAmount, String kind, Long budgetId,
                      Integer statementOrder) {
        // Keep older clients compatible: their submitted row order determines the time.
        public Row(String reference, LocalDate date, LocalDate valueDate, String description,
                   Long amount, String sourceCurrency, Long originalAmount, String kind, Long budgetId) {
            this(reference, date, valueDate, description, amount, sourceCurrency, originalAmount, kind, budgetId, null);
        }
    }
    public record Save(String account, String fileName, Long accountId, List<Row> rows) {}
    public record Result(int imported, int skipped) {}
    public record SuggestionRequest(List<String> names) {}
    public record Suggestion(int index, Long budgetId) {}
    public record BudgetOption(Long id, String name, String icon, LocalDate startAt, LocalDate endAt) {}
    public record History(Long id, String fileName, java.time.Instant createdAt, int count) {}
}
