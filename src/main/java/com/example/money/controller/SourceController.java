package com.example.money.controller;

import com.example.money.entity.Source;
import com.example.money.repository.SourceRepository;
import com.example.money.service.SourceHistoryService;
import org.springframework.transaction.annotation.Transactional;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/sources")
@RequiredArgsConstructor
public class SourceController {

    private final SourceRepository sourceRepository;
    private final SourceHistoryService history;


    private LocalDate selectedDate(LocalDate asOf, String timezone) {
        return asOf != null ? asOf : LocalDate.now(ZoneId.of(timezone == null ? "UTC" : timezone));
    }

    @GetMapping("/expected-balance")
    public ResponseEntity<BigDecimal> getExpectedBalance(@RequestParam(required = false) LocalDate asOf,
            @RequestHeader(value = "X-User-Timezone", required = false) String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");
        BigDecimal total = history.getSources(userId, selectedDate(asOf, timezone)).stream()
                .map(view -> view.balance() == null ? BigDecimal.ZERO : view.balance())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return ResponseEntity.ok(total);
    }

    @GetMapping
    public ResponseEntity<List<SourceHistoryService.SourceView>> getAll(@RequestParam(required = false) LocalDate asOf,
            @RequestHeader(value = "X-User-Timezone", required = false) String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");
        return ResponseEntity.ok(history.getSources(userId, selectedDate(asOf, timezone)));
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Source source, @RequestParam(required = false) LocalDate asOf,
            @RequestHeader(value = "X-User-Timezone", required = false) String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");
        return ResponseEntity.status(HttpStatus.CREATED).body(history.create(userId, selectedDate(asOf, timezone), source));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody Source source,
            @RequestParam(required = false) LocalDate asOf,
            @RequestHeader(value = "X-User-Timezone", required = false) String timezone, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");
        return ResponseEntity.ok(history.update(userId, id, selectedDate(asOf, timezone), source));
    }

    @PutMapping("/reorder")
    @Transactional
    public ResponseEntity<?> reorder(@RequestBody List<Source> reorderedSources, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");
        List<Source> all = sourceRepository.findByUserIdAndIsDeletedFalseOrderBySortOrderAsc(userId);
        Map<Long, Source> owned = new java.util.HashMap<>();
        all.forEach(source -> owned.put(source.getId(), source));
        List<Source> reordered = new ArrayList<>();
        Set<Long> moving = new HashSet<>();
        for (Source incoming : reorderedSources) {
            Source source = owned.get(incoming.getId());
            if (source == null) return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Unauthorized or missing source."));
            if (!moving.add(source.getId())) return ResponseEntity.badRequest().body(Map.of("message", "Duplicate source."));
            reordered.add(source);
        }
        int next = 0;
        List<Source> result = new ArrayList<>();
        for (Source source : all) result.add(moving.contains(source.getId()) ? reordered.get(next++) : source);
        for (int i = 0; i < result.size(); i++) result.get(i).setSortOrder(i);
        sourceRepository.saveAll(result);
        return ResponseEntity.ok(Map.of("message", "Source reordered."));
    }


    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("firebaseUid");

        Optional<Source> optional = sourceRepository.findById(id);
        if (optional.isEmpty()) {
            return ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Source not found."));
        }

        Source source = optional.get();
        if (!source.getUserId().equals(userId) || source.isDeleted()) {
            return ResponseEntity
                    .status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Unauthorized or already deleted."));
        }

        source.setDeleted(true);
        sourceRepository.save(source);

        return ResponseEntity.ok(Map.of("message", "Source deleted."));
    }
}