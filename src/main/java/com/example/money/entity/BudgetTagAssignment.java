package com.example.money.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "budget_tag_assignment", uniqueConstraints = @UniqueConstraint(columnNames = {"budget_id", "tag_id"}))
public class BudgetTagAssignment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "budget_id", nullable = false)
    private Budget budget;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tag_id", nullable = false)
    private BudgetTag tag;
    @Column(nullable = false)
    private boolean deleted = false;
}
