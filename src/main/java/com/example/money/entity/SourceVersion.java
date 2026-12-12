package com.example.money.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_source_version_date", columnNames = {"source_id", "effective_date"}))
public class SourceVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id", nullable = false)
    private Source source;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    private String name;
    private String icon;

    @Column(precision = 19, scale = 4)
    private BigDecimal balance;
}
