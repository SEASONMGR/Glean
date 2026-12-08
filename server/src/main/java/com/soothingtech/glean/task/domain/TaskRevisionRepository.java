package com.soothingtech.glean.task.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TaskRevisionRepository extends JpaRepository<TaskRevision, UUID> {

    List<TaskRevision> findByTaskIdOrderByVersionDesc(UUID taskId, Pageable pageable);

    long countByTaskId(UUID taskId);
}
