package com.taskflow.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.taskflow.entity.Project;
import com.taskflow.enums.ProjectRole;
import com.taskflow.exception.ForbiddenException;
import com.taskflow.repository.ProjectMemberRepository;
import com.taskflow.repository.ProjectRepository;

@Service
public class ProjectAccessService {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;

    public ProjectAccessService(
            ProjectRepository projectRepository,
            ProjectMemberRepository projectMemberRepository
    ) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
    }

    @Transactional(readOnly = true)
    public Project requireMember(Long projectId, Long userId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(ProjectAccessService::accessDenied);
        if (!isOwner(project, userId)
                && !projectMemberRepository.existsByProjectIdAndUserId(projectId, userId)) {
            throw accessDenied();
        }
        return project;
    }

    @Transactional(readOnly = true)
    public Project requireOwner(Long projectId, Long userId) {
        // Behave the same for missing projects and projects the user cannot
        // access so an outsider cannot probe which project ids exist.
        Project project = requireMember(projectId, userId);
        if (!isOwner(project, userId)) {
            throw new ForbiddenException(
                    "PROJECT_OWNER_REQUIRED",
                    "Only the project owner can perform this action."
            );
        }
        return project;
    }

    private static ForbiddenException accessDenied() {
        return new ForbiddenException(
                "PROJECT_ACCESS_DENIED",
                "You do not have access to this project."
        );
    }

    public ProjectRole roleFor(Project project, Long userId) {
        if (isOwner(project, userId)) {
            return ProjectRole.OWNER;
        }
        return projectMemberRepository.findByProjectIdAndUserId(project.getId(), userId)
                .map(member -> member.getProjectRole())
                .orElse(null);
    }

    public static boolean isOwner(Project project, Long userId) {
        return project.getOwner().getId().equals(userId);
    }
}
