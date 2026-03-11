package com.example.money.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Budget {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String userId;



    private String name;

    private int sortOrder;

    @Column(precision = 19, scale = 4)
    private BigDecimal amount;

    private String icon;

    @Column(nullable = false)
    @Builder.Default
    @JsonProperty("isAccumulative")
    private boolean isAccumulative = false;

    private LocalDate startAt;

    private LocalDate endAt;

    @ManyToOne
    @JoinColumn(name = "parent_id")
    private Budget parent;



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