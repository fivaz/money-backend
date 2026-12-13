package com.example.money.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.example.money.json.EmptyStringSerializer;
import com.example.money.json.StringToLocalDateDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;
import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@Entity
@Table(name = "transaction_budget_allocation")
@SQLDelete(sql = "UPDATE transaction_budget_allocation SET is_deleted = true WHERE id = ?")
@SQLRestriction("is_deleted = false")
public class TransactionBudgetAllocation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private Transaction transaction;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "budget_id")
    private Budget budget;

    @JsonIgnore
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean isDeleted = false;

    private String description;

    @JsonSerialize(nullsUsing = EmptyStringSerializer.class)
    @JsonDeserialize(using = StringToLocalDateDeserializer.class)
    private LocalDate referenceDate;

    // Positive integer rappen; the transaction determines the sign.
    @Column(precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;
}
