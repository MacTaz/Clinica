package com.clinica.model.audit;

import jakarta.persistence.*;

/** Single row (id = 1) whose lock serializes audit appends so the hash chain has no forks. */
@Entity
@Table(name = "audit_chain_head")
public class AuditChainHead {

    @Id
    private Integer id;

    @Column(name = "last_hash", nullable = false)
    private String lastHash;

    protected AuditChainHead() {
    }

    public String getLastHash() { return lastHash; }
    public void setLastHash(String lastHash) { this.lastHash = lastHash; }
}
