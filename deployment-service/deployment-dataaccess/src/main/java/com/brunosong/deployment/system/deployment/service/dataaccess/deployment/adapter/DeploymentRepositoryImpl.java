package com.brunosong.deployment.system.deployment.service.dataaccess.deployment.adapter;

import com.brunosong.deployment.system.deployment.service.dataaccess.deployment.repository.ChunkJpaRepository;
import com.brunosong.deployment.system.domain.valueobject.DeploymentStatus;
import com.brunosong.deployment.system.deployment.service.dataaccess.deployment.entity.DeploymentEntity;
import com.brunosong.deployment.system.deployment.service.dataaccess.deployment.mapper.DeploymentDataAccessMapper;
import com.brunosong.deployment.system.deployment.service.dataaccess.deployment.repository.DeploymentJpaRepository;
import com.brunosong.deployment.system.deployment.service.entity.Deployment;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentConflictException;
import com.brunosong.deployment.system.domain.valueobject.TargetId;
import com.brunosong.deployment.system.deployment.service.ports.output.repository.DeploymentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class DeploymentRepositoryImpl implements DeploymentRepository {

    private final DeploymentJpaRepository deploymentJpaRepository;
    private final DeploymentDataAccessMapper deploymentDataAccessMapper;

    /** 규칙 A: 커리큘럼 × 대상마다 진행 중인 배포는 하나(V16) */
    private static final String IN_PROGRESS_INDEX = "uk_deployment_in_progress";

    private final ChunkJpaRepository chunkJpaRepository;
    private final EntityManager entityManager;

    /**
     * 배포와 청크를 함께 저장한다. 같은 트랜잭션에서 findById 로 읽은 배포를 고쳐 저장하는 것이 기본 쓰임이다.
     * 이미 있는 배포는 버전을 꼭 올린다. 과목 성공처럼 배포 행은 그대로이고 청크만 바뀌는 결과도 있기 때문이다.
     * 버전이 안 오르면 동시에 온 두 결과가 서로의 청크를 못 본 채 저장되어,
     * 청크는 모두 반영됐는데 배포는 계속 진행 중으로 남을 수 있다.
     */
    @Override
    public Deployment save(Deployment deployment) {
        UUID id = deployment.getId().getValue();
        Optional<DeploymentEntity> found = deploymentJpaRepository.findById(id);
        if (found.isPresent()) {
            DeploymentEntity entity = found.get();
            entity.updateDeploymentStatus(deployment.getDeploymentStatus());
            entityManager.lock(entity, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        } else {
            deploymentJpaRepository.save(deploymentDataAccessMapper.deploymentToDeploymentEntity(deployment));
        }
        chunkJpaRepository.saveAll(deploymentDataAccessMapper.chunksToChunkEntities(id, deployment.getChunks()));

        // 규칙 A 는 DB 인덱스가 지킨다. 커밋 때 터지면 어느 제약인지 알기 어려워 여기서 미리 써 보고 배포 쪽 말로 바꾼다
        try {
            deploymentJpaRepository.flush();
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMessage()).contains(IN_PROGRESS_INDEX)) {
                throw new DeploymentConflictException("이 커리큘럼을 이 대상에 배포하는 중입니다. 진행 중인 배포가 끝난 뒤에 다시 보내세요");
            }
            throw e;
        }
        return deployment;
    }

    /** 배포를 청크와 함께 되살린다. 청크가 없으면 결과를 처리할 수 없어서 늘 함께 읽는다. */
    @Override
    public Optional<Deployment> findById(UUID deploymentId) {
        return deploymentJpaRepository.findById(deploymentId)
                .map(entity -> deploymentDataAccessMapper.deploymentEntityToDeployment(entity,
                        chunkJpaRepository.findAllById_DeploymentIdOrderById_ChunkNoAsc(deploymentId)));
    }

    @Override
    public List<UUID> findIdsWithChunksSentBefore(Instant sentBefore) {
        return chunkJpaRepository.findDeploymentIdsWaitingForReplySentBefore(sentBefore);
    }

    @Override
    public Optional<UUID> findNewestNewerId(Deployment deployment) {
        return deploymentJpaRepository.findFirstByCurriculumIdAndTargetIdAndCreatedAtAfterOrderByCreatedAtDesc(
                        deployment.getCurriculumId(), deployment.getTargetId().getValue(), deployment.getCreatedAt())
                .map(DeploymentEntity::getId);
    }

    @Override
    public Optional<UUID> findInProgressId(String curriculumId, TargetId targetId) {
        return deploymentJpaRepository.findFirstByCurriculumIdAndTargetIdAndDeploymentStatus(
                        curriculumId, targetId.getValue(), DeploymentStatus.IN_PROGRESS)
                .map(DeploymentEntity::getId);
    }

    @Override
    public Optional<List<Deployment>> findAll() {
        return Optional.of(deploymentJpaRepository.findAll().stream().map(deploymentDataAccessMapper::deploymentEntityToDeployment)
                .collect(Collectors.toList()));
    }

    @Override
    public void updateDeploymentSendResult(Deployment deployment) {
        Optional<DeploymentEntity> result = deploymentJpaRepository.findById(deployment.getId().getValue());
        result.ifPresent(entity -> entity.updateSendResult( deployment.getDeploymentStatus(),
                                                            deployment.getTotalChunkSize() ));
    }
}
