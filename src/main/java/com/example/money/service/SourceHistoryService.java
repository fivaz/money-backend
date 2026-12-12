package com.example.money.service;

import com.example.money.entity.Source;
import com.example.money.entity.SourceVersion;
import com.example.money.repository.SourceRepository;
import com.example.money.repository.SourceVersionRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SourceHistoryService {
    // Legacy sources have no creation date for their value; preserve their original value as a baseline.
    private static final LocalDate BASELINE = LocalDate.of(1, 1, 1);
    private final SourceRepository sources;
    private final SourceVersionRepository versions;

    public record SourceView(Long id, String name, BigDecimal balance, String icon, int sortOrder,
                             LocalDate effectiveDate, LocalDateTime createdAt,
                             @JsonProperty("isDeleted") boolean deleted) {}

    @Transactional(readOnly = true)
    public List<SourceView> getSources(String userId, LocalDate asOf) {
        Map<Long, SourceVersion> latest = new HashMap<>();
        for (SourceVersion version : versions.findVersionsUpTo(userId, asOf)) {
            latest.putIfAbsent(version.getSource().getId(), version);
        }
        return sources.findByUserIdAndIsDeletedFalseOrderBySortOrderAsc(userId).stream()
                .filter(source -> !Boolean.TRUE.equals(source.getHistoryEnabled()) || latest.containsKey(source.getId()))
                .map(source -> toView(source, latest.get(source.getId())))
                .toList();
    }

    @Transactional
    public SourceView create(String userId, LocalDate asOf, Source input) {
        validate(input);
        input.setId(null);
        input.setUserId(userId);
        input.setDeleted(false);
        input.setHistoryEnabled(true);
        Integer highest = sources.findHighestSortOrder(userId);
        input.setSortOrder(highest == null ? 0 : Math.addExact(highest, 1));
        Source saved = sources.save(input);
        SourceVersion version = new SourceVersion();
        version.setSource(saved);
        version.setEffectiveDate(asOf);
        copyFields(input, version);
        versions.save(version);
        return toView(saved, version);
    }

    @Transactional
    public SourceView update(String userId, Long id, LocalDate asOf, Source input) {
        validate(input);
        Source source = sources.findLockedById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source not found."));
        if (!userId.equals(source.getUserId()) || source.isDeleted()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unauthorized or deleted source.");
        }
        if (!Boolean.TRUE.equals(source.getHistoryEnabled())) {
            SourceVersion baseline = new SourceVersion();
            baseline.setSource(source);
            baseline.setEffectiveDate(BASELINE);
            copyFields(source, baseline);
            versions.save(baseline);
            source.setHistoryEnabled(true);
            sources.save(source);
        }
        SourceVersion version = versions.findBySourceIdAndEffectiveDate(id, asOf).orElseGet(() -> {
            SourceVersion created = new SourceVersion();
            created.setSource(source);
            created.setEffectiveDate(asOf);
            return created;
        });
        copyFields(input, version);
        versions.save(version);
        return toView(source, version);
    }

    private void validate(Source input) {
        if (input.getName() == null || input.getName().isBlank() || input.getBalance() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source name and balance are required.");
        }
    }

    private void copyFields(Source source, SourceVersion version) {
        version.setName(source.getName());
        version.setIcon(source.getIcon());
        version.setBalance(source.getBalance());
    }

    private SourceView toView(Source source, SourceVersion version) {
        if (version == null) {
            return new SourceView(source.getId(), source.getName(), source.getBalance(), source.getIcon(), source.getSortOrder(), null, source.getCreatedAt(), source.isDeleted());
        }
        LocalDate effectiveDate = BASELINE.equals(version.getEffectiveDate()) ? null : version.getEffectiveDate();
        return new SourceView(source.getId(), version.getName(), version.getBalance(), version.getIcon(), source.getSortOrder(), effectiveDate, source.getCreatedAt(), source.isDeleted());
    }
}
