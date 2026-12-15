package com.example.money.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "transaction_tag_assignment",
    uniqueConstraints = @UniqueConstraint(columnNames = {"transaction_id", "tag_id"}),
    indexes = @Index(name = "idx_transaction_tag_assignment_tag", columnList = "tag_id"))
public class TransactionTagAssignment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private Transaction transaction;
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "tag_id", nullable = false)
    private BudgetTag tag;
    @Column(nullable = false)
    private boolean deleted = false;
}
