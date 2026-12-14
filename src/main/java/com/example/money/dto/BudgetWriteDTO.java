package com.example.money.dto;

import com.example.money.entity.Budget;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
public class BudgetWriteDTO {
    private String name;
    private int sortOrder;
    private BigDecimal amount;
    private BigDecimal baseAmount;
    private List<BudgetMonthlyAmountDTO> monthlyAmounts;
    private List<Long> tagIds;
    private String icon;
    private LocalDate startAt;
    private LocalDate endAt;
    private Budget parent;
    @JsonProperty("isAccumulative")
    private boolean isAccumulative;

    public Budget toBudget() {
        return Budget.builder().name(name).sortOrder(sortOrder).amount(amount).icon(icon)
                .startAt(startAt).endAt(endAt).parent(parent).isAccumulative(isAccumulative).build();
    }
}
