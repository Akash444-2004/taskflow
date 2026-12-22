package com.taskflow.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.taskflow.entity.AssistantActionAudit;

public interface AssistantActionAuditRepository extends JpaRepository<AssistantActionAudit, Long> {
}
