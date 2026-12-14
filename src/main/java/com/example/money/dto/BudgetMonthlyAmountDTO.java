package com.example.money.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record BudgetMonthlyAmountDTO(LocalDate effectiveMonth, BigDecimal amount) { }
