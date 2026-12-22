package com.taskflow.entity;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;

import com.taskflow.enums.AssistantMessageRole;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "assistant_messages")
public class AssistantMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private AssistantConversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssistantMessageRole role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "tool_traces", nullable = false, columnDefinition = "TEXT")
    private String toolTraces = "[]";

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public AssistantConversation getConversation() {
        return conversation;
    }

    public void setConversation(AssistantConversation conversation) {
        this.conversation = conversation;
    }

    public AssistantMessageRole getRole() {
        return role;
    }

    public void setRole(AssistantMessageRole role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getToolTraces() {
        return toolTraces;
    }

    public void setToolTraces(String toolTraces) {
        this.toolTraces = toolTraces;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
