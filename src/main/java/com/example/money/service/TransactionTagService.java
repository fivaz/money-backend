package com.example.money.service;

import com.example.money.entity.BudgetTag;
import com.example.money.entity.Transaction;
import com.example.money.entity.TransactionTagAssignment;
import com.example.money.repository.BudgetTagRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TransactionTagService {
    private final BudgetTagRepository tags;

    /** An omitted tagIds property preserves existing assignments for older clients. */
    public void replace(Transaction transaction, String userId, List<Long> tagIds) {
        if (tagIds == null) return;
        Set<Long> unique = new LinkedHashSet<>(tagIds);
        if (unique.contains(null) || unique.size() != tagIds.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tag selection.");
        Map<Long, BudgetTag> selected = new HashMap<>();
        for (Long id : unique) selected.put(id, tags.findByIdAndUserIdAndIsDeletedFalse(id, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tag selection.")));
        Set<TransactionTagAssignment> existing = transaction.getTagAssignments();
        if (existing == null) { existing = new LinkedHashSet<>(); transaction.setTagAssignments(existing); }
        Map<Long, TransactionTagAssignment> byTag = existing.stream().collect(Collectors.toMap(a -> a.getTag().getId(), a -> a));
        existing.forEach(a -> a.setDeleted(true));
        for (Long id : unique) {
            TransactionTagAssignment assignment = byTag.get(id);
            if (assignment == null) {
                assignment = new TransactionTagAssignment();
                assignment.setTransaction(transaction);
                assignment.setTag(selected.get(id));
                existing.add(assignment);
            }
            assignment.setDeleted(false);
        }
    }
}
