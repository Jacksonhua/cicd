package com.local.cicd.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "registry")
@Getter
@Setter
@NoArgsConstructor
public class Registry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 300)
    private String host;

    @Column(length = 200)
    private String namespace;

    @Column(nullable = false, length = 200)
    private String username;

    @Column(nullable = false, length = 2000)
    private String passwordEnc;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
