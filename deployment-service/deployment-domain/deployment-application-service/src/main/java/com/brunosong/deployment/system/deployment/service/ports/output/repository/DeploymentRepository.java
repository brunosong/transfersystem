package com.brunosong.deployment.system.deployment.service.ports.output.repository;

import com.brunosong.deployment.system.deployment.service.entity.Deployment;
import com.brunosong.deployment.system.domain.valueobject.TargetId;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeploymentRepository {

    Deployment save(Deployment deployment);

    Optional<Deployment> findById(UUID deploymentId);

    /** 이 시각 전에 보낸 뒤 아직 응답을 기다리는 청크가 있는 배포의 ID */
    List<UUID> findIdsWithChunksSentBefore(Instant sentBefore);

    /** 같은 커리큘럼 × 대상에서 이 배포보다 나중에 만든 배포 중 가장 최근 것의 ID(규칙 B) */
    Optional<UUID> findNewestNewerId(Deployment deployment);

    /** 이 커리큘럼 × 대상으로 진행 중인 배포의 ID(규칙 A). 인덱스가 하나만 허락한다 */
    Optional<UUID> findInProgressId(String curriculumId, TargetId targetId);

    Optional<List<Deployment>> findAll();

    void updateDeploymentSendResult(Deployment deployment);

}
