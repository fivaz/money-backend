package com.example.money.service;

import com.example.money.dto.BudgetTagDTO;
import com.example.money.entity.Budget;
import com.example.money.entity.BudgetTag;
import com.example.money.entity.BudgetTagAssignment;
import com.example.money.repository.BudgetTagAssignmentRepository;
import com.example.money.repository.BudgetTagRepository;
import com.example.money.repository.TransactionTagAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BudgetTagService {
    private final BudgetTagRepository tags;
    private final BudgetTagAssignmentRepository assignments;
    private final TransactionTagAssignmentRepository transactionAssignments;

    @Transactional(readOnly = true)
    public List<BudgetTagDTO> list(String userId) {
        Map<Long, List<Long>> budgetIds = assignments.findActiveForUser(userId).stream().collect(Collectors.groupingBy(
            a -> a.getTag().getId(), Collectors.mapping(a -> a.getBudget().getId(), Collectors.toList())));
        Map<Long, Long> transactionCounts = transactionAssignments.countActiveByTagForUser(userId).stream()
            .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
        return tags.findByUserIdAndIsDeletedFalseOrderByNameAsc(userId).stream()
            .map(t -> new BudgetTagDTO(t.getId(), t.getName(), t.getColor(), budgetIds.getOrDefault(t.getId(), List.of()), transactionCounts.getOrDefault(t.getId(), 0L))).toList();
    }

    @Transactional
    public BudgetTagDTO save(String userId, Long id, String name, String color) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 80 || color == null || !color.matches("#[0-9a-fA-F]{6}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A name and a valid hex color are required.");
        if (tags.findByUserIdAndIsDeletedFalseOrderByNameAsc(userId).stream().anyMatch(t -> !t.getId().equals(id) && t.getName().equalsIgnoreCase(trimmed)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A tag with that name already exists.");
        BudgetTag tag = id == null ? new BudgetTag() : tags.findByIdAndUserIdAndIsDeletedFalse(id, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tag not found."));
        tag.setUserId(userId); tag.setName(trimmed); tag.setColor(color.toLowerCase(Locale.ROOT)); tags.saveAndFlush(tag);
        return list(userId).stream().filter(t -> t.id().equals(tag.getId())).findFirst().orElseThrow();
    }

    @Transactional
    public void delete(String userId, Long id) {
        BudgetTag tag = tags.findByIdAndUserIdAndIsDeletedFalse(id, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tag not found."));
        tag.setDeleted(true);
        assignments.findActiveForTag(id).forEach(a -> a.setDeleted(true));
        transactionAssignments.findActiveForTag(id).forEach(a -> a.setDeleted(true));
    }

    @Transactional
    public void replace(Budget budget, String userId, List<Long> tagIds) {
        if (tagIds == null) return;
        Set<Long> unique = new LinkedHashSet<>(tagIds);
        if (unique.contains(null) || unique.size() != tagIds.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tag selection.");
        Map<Long, BudgetTag> selected = new HashMap<>();
        for (Long id : unique) selected.put(id, tags.findByIdAndUserIdAndIsDeletedFalse(id, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tag selection.")));
        List<BudgetTagAssignment> existing = assignments.findAllForBudget(budget.getId());
        Map<Long, BudgetTagAssignment> byTag = existing.stream().collect(Collectors.toMap(a -> a.getTag().getId(), a -> a));
        existing.forEach(a -> a.setDeleted(true));
        for (Long id : unique) {
            BudgetTagAssignment assignment = byTag.get(id);
            if (assignment == null) { assignment = new BudgetTagAssignment(); assignment.setBudget(budget); assignment.setTag(selected.get(id)); existing.add(assignment); }
            assignment.setDeleted(false);
        }
        assignments.saveAll(existing);
    }
}
