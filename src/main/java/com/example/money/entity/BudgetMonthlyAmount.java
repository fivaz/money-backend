package com.example.money.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Check;
import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@Entity
@Table(name = "budget_monthly_amount", uniqueConstraints = @UniqueConstraint(columnNames = {"budget_id", "effective_month"}))
@Check(constraints = "EXTRACT(DAY FROM effective_month) = 1 AND amount >= 0 AND amount = FLOOR(amount)")
public class BudgetMonthlyAmount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "budget_id", nullable = false)
    private Budget budget;

    @Column(name = "effective_month", nullable = false)
    private LocalDate effectiveMonth;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false)
    private boolean deleted = false;
}
