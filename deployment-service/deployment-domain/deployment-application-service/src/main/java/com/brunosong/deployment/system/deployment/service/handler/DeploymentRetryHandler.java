package com.brunosong.deployment.system.deployment.service.handler;

import com.brunosong.deployment.system.deployment.service.entity.Chunk;
import com.brunosong.deployment.system.deployment.service.entity.Deployment;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentConflictException;
import com.brunosong.deployment.system.deployment.service.exception.DeploymentNotFoundException;
import com.brunosong.deployment.system.deployment.service.mapper.DeploymentDataMapper;
import com.brunosong.deployment.system.deployment.service.outbox.scheduler.DeploymentOutboxHelper;
import com.brunosong.deployment.system.deployment.service.ports.output.repository.ChunkPayloadRepository;
import com.brunosong.deployment.system.deployment.service.ports.output.repository.DeploymentRepository;
import com.brunosong.deployment.system.domain.DomainConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class DeploymentRetryHandler {

    private final DeploymentRepository deploymentRepository;
    private final ChunkPayloadRepository chunkPayloadRepository;
    private final DeploymentOutboxHelper deploymentOutboxHelper;
    private final DeploymentDataMapper deploymentDataMapper;

    /**
     * 실패한 배포를 다시 보낸다(기능 문서 domain/retry.md).
     * 무엇을 보낼지는 도메인이 정하고, 여기서는 도메인이 모르는 두 가지를 확인한다.
     * 더 최근 배포가 있는지(규칙 B), 보낼 청크 내용이 남아 있는지.
     * 상태 저장과 아웃박스 행을 한 트랜잭션에 묶는다(ADR 0004). 거절하면 아무것도 저장되지 않는다.
     */
    @Transactional
    public List<Chunk> retry(UUID deploymentId) {
        Deployment deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new DeploymentNotFoundException("deploymentId is " + deploymentId));

        // 1. 도메인에 재전송을 맡긴다. 실패한 배포가 아니면 도메인이 거절한다.
        //    실패 청크는 시도 +1, 뼈대가 반영돼 있으면 기다리던 과목도 돌려받는다
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of(DomainConstants.UTC));
        List<Chunk> toSend = deployment.retry(now.toInstant());

        // 2. 규칙 B: 옛 배포의 내용으로 새 배포가 넣은 내용을 덮어쓰면 안 된다.
        //    여기서 거절하면 1에서 바꾼 상태는 저장되지 않는다
        Optional<UUID> newer = deploymentRepository.findNewestNewerId(deployment);
        if (newer.isPresent()) {
            throw new DeploymentConflictException("더 최근 배포가 있어 재전송할 수 없습니다. 재배포하세요", newer.get());
        }
        // 3. 같은 내용을 보낸다(불변식 4). 내용이 지워졌으면 원본을 다시 읽지 않고 거절한다
        if (!chunkPayloadRepository.exists(deploymentId)) {
            throw new DeploymentConflictException("청크 내용이 지워져 재전송할 수 없습니다. 재배포하세요");
        }

        // 4. 배포와 청크 상태를 저장한다
        deploymentRepository.save(deployment);

        // 5. 돌려받은 청크를 새 시도 번호로 아웃박스에 넣는다. 내용은 발행할 때 내용 표에서 읽는다
        for (Chunk chunk : toSend) {
            deploymentOutboxHelper.saveDeploymentOutboxMessage(deploymentDataMapper.toDeploymentEventPayload(
                    deployment, chunk.getNo(), chunk.getAttempt(), now));
        }
        return toSend;
    }
}
