package com.example.money.imports;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.Instant;

@Entity
@Getter @Setter @NoArgsConstructor
public class StatementImport {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false) private String userId;
    @Column(nullable = false, length = 255) private String fileName;
    @Column(nullable = false) private Instant createdAt;
    @Column(nullable = false) private int count;
    @Column(nullable = false) private boolean deleted;
}
