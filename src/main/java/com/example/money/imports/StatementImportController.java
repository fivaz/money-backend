package com.example.money.imports;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;
import static com.example.money.imports.ImportRequests.*;

@RestController
@RequestMapping("/statement-imports")
@RequiredArgsConstructor
public class StatementImportController {
    private final StatementImportService service;
    private String user(HttpServletRequest request) { return (String) request.getAttribute("firebaseUid"); }
    @GetMapping public List<History> history(HttpServletRequest request) { return service.history(user(request)); }
    @GetMapping("/budgets") public List<BudgetOption> budgets(HttpServletRequest request) { return service.budgetOptions(user(request)); }
    @PostMapping("/suggestions") public List<Suggestion> suggestions(@RequestBody SuggestionRequest input, HttpServletRequest request) { return service.suggestions(user(request), input); }
    @PostMapping("/check") public Map<String, List<String>> check(@RequestBody Check input, HttpServletRequest request) {
        return Map.of("duplicates", service.check(user(request), input));
    }
    @PostMapping public Result save(@RequestBody Save input, @RequestHeader("X-User-Timezone") String timezone, HttpServletRequest request) {
        try { return service.save(user(request), input, timezone); }
        catch (DataIntegrityViolationException e) { throw new ResponseStatusException(HttpStatus.CONFLICT, "Import changed concurrently. Check the statement again."); }
    }
    @DeleteMapping("/{id}") public Map<String, Integer> undo(@PathVariable Long id, HttpServletRequest request) {
        return Map.of("removed", service.undo(user(request), id));
    }
}
