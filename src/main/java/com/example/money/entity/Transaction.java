package com.example.money.entity;
import com.example.money.json.EmptyStringSerializer;
import com.example.money.json.StringToLocalDateDeserializer;
import com.fasterxml.jackson.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import jakarta.persistence.*;
import lombok.NoArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;
import org.hibernate.annotations.BatchSize;

@Data
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_statement_transaction", columnNames = {"user_id", "source_account_hash", "source_currency", "source_reference"}))
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String userId;


    private String description;

    @Column(precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;

    @Column(nullable = false)
    private OffsetDateTime date;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "budget_id")
    private Budget budget;

    @Builder.Default
    @OneToMany(mappedBy = "transaction", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("id ASC")
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private List<TransactionBudgetAllocation> allocations = new ArrayList<>();

    @Builder.Default
    @OneToMany(mappedBy = "transaction", cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    @BatchSize(size = 100)
    @JsonIgnore
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private Set<TransactionTagAssignment> tagAssignments = new LinkedHashSet<>();

    @Transient
    @JsonIgnore
    private List<Long> requestedTagIds;

    @JsonProperty("tagIds")
    public List<Long> getTagIds() {
        if (tagAssignments == null) return List.of();
        return tagAssignments.stream().filter(a -> !a.isDeleted() && !a.getTag().isDeleted())
                .map(a -> a.getTag().getId()).sorted().toList();
    }

    @JsonProperty("tagIds")
    public void setTagIds(List<Long> ids) { this.requestedTagIds = ids; }

    @JsonIgnore
    public BigDecimal amountForBudget(Long budgetId) {
        if (allocations != null && !allocations.isEmpty()) {
            return allocations.stream().filter(a -> a.getBudget() != null && a.getBudget().getId().equals(budgetId))
                    .map(TransactionBudgetAllocation::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .multiply(BigDecimal.valueOf(amount.signum()));
        }
        return budget != null && budget.getId().equals(budgetId) ? amount : BigDecimal.ZERO;
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "destination_id")
    private Account destination;

    @JsonProperty("isPaid")
    private boolean isPaid = false;

    @JsonSerialize(nullsUsing = EmptyStringSerializer.class)
    @JsonDeserialize(using = StringToLocalDateDeserializer.class)
    private LocalDate referenceDate;

    @JsonSerialize(nullsUsing = EmptyStringSerializer.class)
    @JsonDeserialize(using = StringToLocalDateDeserializer.class)
    private LocalDate spreadStart;

    @JsonSerialize(nullsUsing = EmptyStringSerializer.class)
    @JsonDeserialize(using = StringToLocalDateDeserializer.class)
    private LocalDate spreadEnd;


    // Import identity is hidden from regular transaction API responses and cannot be edited there.
    @JsonIgnore
    @Column(length = 64)
    private String sourceAccountHash;

    @JsonIgnore
    @Column(length = 3)
    private String sourceCurrency;

    @JsonIgnore
    @Column(length = 30)
    private String sourceReference;

    @JsonIgnore
    private Long statementImportId;

    @JsonIgnore
    private LocalDate sourceValueDate;

    @JsonIgnore
    private Long sourceOriginalAmount;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder.Default
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("isDeleted")
    private boolean isDeleted = false;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}