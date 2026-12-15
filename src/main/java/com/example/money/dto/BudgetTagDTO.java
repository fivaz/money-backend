package com.example.money.dto;

import java.util.List;

public record BudgetTagDTO(Long id, String name, String color, List<Long> budgetIds, long transactionCount) {}
