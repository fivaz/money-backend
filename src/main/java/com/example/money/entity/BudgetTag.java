package com.example.money.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "budget_tag")
public class BudgetTag {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private String userId;
    @Column(nullable = false, length = 80)
    private String name;
    @Column(nullable = false, length = 7)
    private String color;
    @Column(nullable = false)
    private boolean isDeleted = false;
}
