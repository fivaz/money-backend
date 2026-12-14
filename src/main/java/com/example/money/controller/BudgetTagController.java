package com.example.money.controller;

import com.example.money.dto.BudgetTagDTO;
import com.example.money.service.BudgetTagService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/budget-tags")
@RequiredArgsConstructor
public class BudgetTagController {
    private final BudgetTagService service;
    record TagInput(String name, String color) {}
    private String user(HttpServletRequest request) { return (String) request.getAttribute("firebaseUid"); }
    @GetMapping public List<BudgetTagDTO> list(HttpServletRequest request) { return service.list(user(request)); }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public BudgetTagDTO create(@RequestBody TagInput input, HttpServletRequest request) { return service.save(user(request), null, input.name(), input.color()); }
    @PutMapping("/{id}") public BudgetTagDTO update(@PathVariable Long id, @RequestBody TagInput input, HttpServletRequest request) { return service.save(user(request), id, input.name(), input.color()); }
    @DeleteMapping("/{id}") public Map<String, String> delete(@PathVariable Long id, HttpServletRequest request) { service.delete(user(request), id); return Map.of("message", "Tag deleted."); }
}
