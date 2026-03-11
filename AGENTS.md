# AGENTS.md - Guidance for AI Coding Agents

## Project Overview
A Spring Boot 3 financial tracking backend (PostgreSQL) with multi-user support via Firebase authentication. Three-layer architecture: Controllers → Services → Repositories (JPA). REST API for managing accounts, transactions, budgets, and expense summaries.

## Architecture & Data Flow

### Core Entities & Relationships
- **Account**: User's money container (checking, savings, etc.). Multi-owned per userId.
- **Transaction**: Core ledger entry with amount, date, optional Budget link. Supports "spreading" across dates.
- **Budget**: Spending category with optional rollover (accumulative) logic.
- **Source**: Lookup table (appears unused but defined).

### Request Pipeline
```
HttpServletRequest 
  → FirebaseAuthFilter (validates Bearer token, sets firebaseUid as request attribute)
  → Controller (extracts userId via: String userId = (String) request.getAttribute("firebaseUid"))
  → Service (business logic, validation)
  → Repository (data access)
```

### Critical Date/Timezone Patterns
- **Timezone Header Required**: Most endpoints expect `X-User-Timezone` header (IANA timezone string).
- **Date Handling**: 
  - `OffsetDateTime` for transaction.date (wall-clock time with offset)
  - `LocalDate` for referenceDate, spreadStart, spreadEnd (business dates)
  - Always convert between user timezone and UTC for range queries
  - Use `ZoneId.of(timezone)` to parse header, then `YearMonth` for month calculations

### Soft Deletes
All entities have `isDeleted` boolean (default false). Never hard-delete; always update this flag. Queries must filter: `t.isDeleted = false`.

## Multi-Tenancy & Security

### User Isolation
Every query must filter by `userId`:
- Controller extracts from request attribute
- Service/Repository enforces via WHERE clause
- No endpoint exposes data across users

### Firebase Integration
- **FirebaseAuthFilter** verifies Bearer token (Firebase session cookie from Next.js frontend)
- Dev mode: if profile contains "swagger" and `app.firebase.test-uid` is set, uses mock UID
- Production: rejects requests without valid Firebase token

### Lombok Data
All entities use `@Data` annotation (auto-generates getters, setters, equals, hashCode, toString).

## Repository Query Patterns

### Complex Date Ranges
Transactions support three date modes simultaneously:
1. **Spread-based** (spreadStart/spreadEnd): "Budget allocated across this period"
2. **Reference-based** (referenceDate): "Billing statement date"
3. **Simple** (date): "Fallback when no spread/reference"

Repositories use nested OR conditions to handle all three. Example from `findByBudgetIdAndUserIdAndDateRange`:
```sql
(referenceDate BETWEEN ? AND ?)
OR (spreadStart IS NOT NULL AND spreadStart <= ? AND spreadEnd >= ?)
OR ((spreadStart IS NULL OR spreadEnd IS NULL) AND date BETWEEN ? AND ?)
```

### Full-Text Search
**TransactionRepository.searchByDescriptionOrBudgetName()** uses PostgreSQL trigram index (gin_trgm_ops) for fuzzy matching. Queries converted to lowercase before search.

### Join Strategy
Use JOIN FETCH for eager loading to avoid N+1:
```java
JOIN FETCH t.account
LEFT JOIN FETCH t.destination  // Optional one-to-one
LEFT JOIN FETCH t.budget       // Optional many-to-one
```

## Project-Specific Conventions

### DTOs
- `MonthlyExpenseSummary`: Query result DTO for monthly summaries
- `BudgetDetailsDTO`: Rich budget with calculated rollover state
- Pattern: Query returns only needed fields (projection), DTOs avoid circular references

### JSON Serialization
- **Custom deserializers** in `com.example.money.json`:
  - `StringToLocalDateDeserializer`: Accepts date strings
  - `EmptyStringSerializer`: Converts null to "" for optional date fields
- **Jackson config** (`JacksonConfig`): Disables eager loading of lazy Hibernate relationships during serialization (prevents N+1)

### Service Layer Helpers
`TransactionService`:
- `doesNotOwnAccount()`: Validates account ownership before save (throws 403)
- `copyUpdatableFields()`: Partial update helper—never copies userId, id, deleted flags
- `hasBudget()`: Null-safe budget check

## Build & Test

### Build Commands
- **Gradle wrapper**: `./gradlew build` (handles Spring Boot 3.5.0)
- **Development**: `./gradlew bootRun` (auto-reload via Spring Boot DevTools not configured; full rebuild needed)
- **Tests**: `./gradlew test` (uses JUnit Platform launcher)

### Spring Boot 3 & Java 17
- Toolchain enforced: Java 17+
- Jakarta EE (not javax)
- Hibernate 6 with `spring-boot-starter-data-jpa`

### Key Dependencies
- Spring Boot 3.5.0, JPA, Web, Actuator
- Firebase Admin SDK 9.2.0
- SpringDoc OpenAPI 2.5.0 (Swagger UI at `/swagger-ui`)
- PostgreSQL driver (runtime)
- Lombok (compile-time code gen)
- Hibernate Validator 9.0.0
- Jackson Datatype Hibernate6 (lazy-load control)

### Actuator Endpoints
Enabled: `/actuator/health`, `/actuator/info`, `/actuator/metrics`, `/actuator/env`. Shutdown disabled.

## Common Workflows

1. **Add a new endpoint**:
   - Controller method extracts userId from request attribute
   - Call service for logic, repository for data
   - Return ResponseEntity<T> with appropriate HttpStatus
   - Remember X-User-Timezone header if date logic needed

2. **Create a new entity**:
   - Add userId field (partition key), isDeleted boolean, @PrePersist onCreate()
   - Create JpaRepository interface
   - Apply @Data, use OffsetDateTime for wall-clock, LocalDate for business dates

3. **Query with date ranges**:
   - Accept asOf (LocalDate) + X-User-Timezone
   - Convert to YearMonth → startOfMonth/endOfMonth in user timezone
   - Convert to OffsetDateTime for database queries
   - Use timezone-aware calculations in AccountController.getTransactionsByAccountAndMonth()

4. **Update entity fields**:
   - Never copy userId, id, isDeleted directly
   - Use TransactionService.copyUpdatableFields() pattern for partial updates
   - Validate ownership before save

## Exception Handling
Use `ResponseStatusException`:
```java
throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid account");
throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
```
