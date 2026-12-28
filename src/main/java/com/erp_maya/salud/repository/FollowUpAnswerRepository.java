package com.erp_maya.salud.repository;

import com.erp_maya.salud.domain.FollowUpAnswer;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;

@Repository
public interface FollowUpAnswerRepository extends JpaRepository<FollowUpAnswer, Long> {

    /** Las respuestas de varios controles, de la primera a la última. */
    List<FollowUpAnswer> findByFollowUpIdInOrderById(List<Long> followUpIds);
}
